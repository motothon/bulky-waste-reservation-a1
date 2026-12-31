package jp.kakuu.paymentstub;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 別紙4 の契約試験。スタブを起動し、市の仕組みの代わりに WireMock で通知を受けて、入力 → 期待結果を確かめる。
 * 署名は試験側で JDK の Mac を使って独立に計算し直す（スタブの Signature クラスは使わない）。
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PaymentStubContractTest {

    static final String SECRET = "contract-test-secret-0123456789";
    static final WireMockServer RECEIVER = new WireMockServer(wireMockConfig().dynamicPort());

    static {
        RECEIVER.start();
    }

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry registry) {
        registry.add("stub.webhook-url", () -> RECEIVER.baseUrl() + "/webhooks/payment");
        registry.add("stub.webhook-secret", () -> SECRET);
        registry.add("stub.webhook-retry-delay", () -> "200ms");
        registry.add("stub.webhook-max-attempts", () -> "4");
        registry.add("stub.refund-hang", () -> "3s");
    }

    @AfterAll
    static void stopReceiver() {
        RECEIVER.stop();
    }

    @LocalServerPort
    int port;

    private final HttpClient http = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();

    @BeforeEach
    void reset() throws Exception {
        RECEIVER.resetAll();
        RECEIVER.stubFor(post(urlEqualTo("/webhooks/payment")).willReturn(aResponse().withStatus(200)));
        call("DELETE", "/_test/state", "");
    }

    // ---- POST /payments・GET /payments/{id} ----

    @Test
    void 支払を始めるとpayment_idとpay_urlが返り_調べるとpendingで返金0() throws Exception {
        HttpResponse<String> res = call("POST", "/payments", "{\"order_id\":\"R-0001\",\"amount\":3600,\"return_url\":\"http://app/r\"}");
        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(res.body());
        String paymentId = body.get("payment_id").asString();
        assertThat(paymentId).startsWith("pay_");
        assertThat(body.get("pay_url").asString()).endsWith("/pay/" + paymentId);

        JsonNode view = json.readTree(call("GET", "/payments/" + paymentId, "").body());
        assertThat(view.get("status").asString()).isEqualTo("pending");
        assertThat(view.get("amount").asLong()).isEqualTo(3600);
        assertThat(view.get("refunded_amount").asLong()).isZero();
    }

    @Test
    void 入力が不正なら400_無い支払は404() throws Exception {
        assertThat(call("POST", "/payments", "{\"order_id\":\"R\",\"amount\":0,\"return_url\":\"http://a\"}").statusCode()).isEqualTo(400);
        assertThat(call("POST", "/payments", "{\"order_id\":\"R\",\"amount\":100.5,\"return_url\":\"http://a\"}").statusCode())
                .isEqualTo(400);
        assertThat(call("POST", "/payments", "{\"amount\":100,\"return_url\":\"http://a\"}").statusCode()).isEqualTo(400);
        assertThat(call("POST", "/payments", "{not json").statusCode()).isEqualTo(400);
        assertThat(call("GET", "/payments/pay_unknown", "").statusCode()).isEqualTo(404);
        assertThat(call("POST", "/payments", "{\"order_id\":\"R\",\"amount\":100,\"return_url\":\"http://localhost/done page\"}")
                .statusCode()).as("URL として読めない return_url").isEqualTo(400);
        assertThat(call("POST", "/payments", "{\"order_id\":\"R\",\"amount\":100,\"return_url\":\"javascript:alert(1)\"}")
                .statusCode()).as("http(s) 以外の return_url").isEqualTo(400);
    }

    @Test
    void 試験の状態を消すと_予約済みの遅れた通知も送らない() throws Exception {
        String paymentId = createPayment("R-0007", 400);
        complete(paymentId, "{\"outcome\":\"succeeded\",\"delivery\":\"delayed\",\"delay_seconds\":1}");

        call("DELETE", "/_test/state", "");

        Thread.sleep(2000);
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/webhooks/payment")))).isEmpty();
        assertThat(call("GET", "/_test/webhook-deliveries", "").body()).isEqualTo("[]");
    }

    // ---- 起こし方 (1)〜(4) と通知の形・署名・再送 ----

    @Test
    void 起こし方1_支払成功で別紙4の項目と正しい署名の通知が1回届く() throws Exception {
        String paymentId = createPayment("R-0002", 2400);
        Instant before = Instant.now();

        complete(paymentId, "{\"outcome\":\"succeeded\"}");

        LoggedRequest req = awaitRequests(1).get(0);
        JsonNode event = json.readTree(req.getBodyAsString());
        assertThat(event.propertyNames()).containsExactly("event_id", "type", "payment_id", "order_id", "amount", "occurred_at");
        assertThat(event.get("type").asString()).isEqualTo("payment.succeeded");
        assertThat(event.get("payment_id").asString()).isEqualTo(paymentId);
        assertThat(event.get("order_id").asString()).isEqualTo("R-0002");
        assertThat(event.get("amount").asLong()).isEqualTo(2400);
        assertThat(Instant.parse(event.get("occurred_at").asString())).isBetween(before.minusSeconds(1), Instant.now());
        assertThat(req.getHeader("X-Signature")).isEqualTo(independentHmacHex(req.getBody())).matches("^[0-9a-f]{64}$");
        assertThat(status(paymentId)).isEqualTo("succeeded");
        Thread.sleep(600);
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/webhooks/payment")))).hasSize(1);
    }

    @Test
    void 起こし方2_支払失敗でpayment_failedが届き_状態はfailed() throws Exception {
        String paymentId = createPayment("R-0003", 400);

        complete(paymentId, "{\"outcome\":\"failed\"}");

        JsonNode event = json.readTree(awaitRequests(1).get(0).getBodyAsString());
        assertThat(event.get("type").asString()).isEqualTo("payment.failed");
        assertThat(status(paymentId)).isEqualTo("failed");
    }

    @Test
    void 起こし方3_2xxを返しても同じ通知が2回届く() throws Exception {
        String paymentId = createPayment("R-0004", 800);

        complete(paymentId, "{\"outcome\":\"succeeded\",\"delivery\":\"duplicate\"}");

        List<LoggedRequest> reqs = awaitRequests(2);
        assertThat(reqs.get(0).getBodyAsString()).isEqualTo(reqs.get(1).getBodyAsString());
        assertThat(reqs.get(0).getHeader("X-Signature")).isEqualTo(reqs.get(1).getHeader("X-Signature"));
    }

    @Test
    void 起こし方4_通知が遅れて届き_occurred_atは支払の時刻のまま() throws Exception {
        String paymentId = createPayment("R-0005", 1200);
        Instant completedAt = Instant.now();

        complete(paymentId, "{\"outcome\":\"succeeded\",\"delivery\":\"delayed\",\"delay_seconds\":2}");

        Thread.sleep(1000);
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/webhooks/payment")))).isEmpty();
        assertThat(status(paymentId)).isEqualTo("succeeded");
        LoggedRequest req = awaitRequests(1).get(0);
        Instant occurredAt = Instant.parse(json.readTree(req.getBodyAsString()).get("occurred_at").asString());
        assertThat(Duration.between(occurredAt, req.getLoggedDate().toInstant())).isGreaterThanOrEqualTo(Duration.ofMillis(1900));
        assertThat(occurredAt).isBetween(completedAt.minusSeconds(1), completedAt.plusSeconds(1));
    }

    @Test
    void 受け口が2xx以外を返すと同じ通知を再送する() throws Exception {
        RECEIVER.resetAll();
        RECEIVER.stubFor(post(urlEqualTo("/webhooks/payment")).inScenario("retry").whenScenarioStateIs(Scenario.STARTED)
                .willReturn(aResponse().withStatus(500)).willSetStateTo("ok"));
        RECEIVER.stubFor(post(urlEqualTo("/webhooks/payment")).inScenario("retry").whenScenarioStateIs("ok")
                .willReturn(aResponse().withStatus(204)));
        String paymentId = createPayment("R-0006", 400);

        complete(paymentId, "{\"outcome\":\"succeeded\"}");

        List<LoggedRequest> reqs = awaitRequests(2);
        assertThat(reqs.get(0).getBodyAsString()).isEqualTo(reqs.get(1).getBodyAsString());
        JsonNode attempts = json.readTree(call("GET", "/_test/webhook-deliveries", "").body());
        assertThat(attempts.findValuesAsString("status_code")).containsExactly("500", "204");
        Thread.sleep(800);
        assertThat(RECEIVER.findAll(postRequestedFor(urlEqualTo("/webhooks/payment")))).hasSize(2);
    }

    // ---- POST /refunds ----

    @Test
    void 返金するとrefund_idが返り_返金済み額が増える() throws Exception {
        String paymentId = paidPayment("R-0010", 3600);

        HttpResponse<String> res = refund(paymentId, 1200, UUID.randomUUID().toString());

        assertThat(res.statusCode()).isEqualTo(200);
        JsonNode body = json.readTree(res.body());
        assertThat(body.get("refund_id").asString()).startsWith("re_");
        assertThat(body.get("status").asString()).isEqualTo("succeeded");
        assertThat(refunded(paymentId)).isEqualTo(1200);
    }

    @Test
    void 支払額を超える返金は422で_返金済み額は変わらない() throws Exception {
        String paymentId = paidPayment("R-0011", 1000);
        assertThat(refund(paymentId, 600, UUID.randomUUID().toString()).statusCode()).isEqualTo(200);

        assertThat(refund(paymentId, 401, UUID.randomUUID().toString()).statusCode()).isEqualTo(422);
        assertThat(refunded(paymentId)).isEqualTo(600);
        assertThat(refund(paymentId, 400, UUID.randomUUID().toString()).statusCode()).isEqualTo(200);
        assertThat(refunded(paymentId)).isEqualTo(1000);
    }

    @Test
    void 桁あふれする巨大な返金額でも支払額を超える返金は422() throws Exception {
        String paymentId = paidPayment("R-0016", 1000);
        assertThat(refund(paymentId, 1, UUID.randomUUID().toString()).statusCode()).isEqualTo(200);

        HttpResponse<String> huge = refund(paymentId, Long.MAX_VALUE, UUID.randomUUID().toString());

        assertThat(huge.statusCode()).isIn(400, 422);
        assertThat(refunded(paymentId)).isEqualTo(1);
    }

    @Test
    void 未払いの支払への返金は422() throws Exception {
        String paymentId = createPayment("R-0012", 1000);
        assertThat(refund(paymentId, 100, UUID.randomUUID().toString()).statusCode()).isEqualTo(422);
    }

    @Test
    void 同じrequest_idの返金は二重に実行しない() throws Exception {
        String paymentId = paidPayment("R-0013", 2000);
        String requestId = UUID.randomUUID().toString();

        String first = json.readTree(refund(paymentId, 2000, requestId).body()).get("refund_id").asString();
        HttpResponse<String> again = refund(paymentId, 2000, requestId);

        assertThat(again.statusCode()).isEqualTo(200);
        assertThat(json.readTree(again.body()).get("refund_id").asString()).isEqualTo(first);
        assertThat(refunded(paymentId)).isEqualTo(2000);
        assertThat(refund(paymentId, 1, requestId).statusCode()).as("同じ request_id で中身が違う").isEqualTo(409);
    }

    @Test
    void 起こし方5a_返事が返らないが返金は済んでいる_同じrequest_idの再送で二重にならない() throws Exception {
        String paymentId = paidPayment("R-0014", 1600);
        call("PUT", "/_test/payments/" + paymentId + "/refund-behavior", "{\"mode\":\"no_response_applied\"}");
        String requestId = UUID.randomUUID().toString();

        assertTimesOut(() -> refundWithTimeout(paymentId, 1600, requestId, Duration.ofSeconds(1)));

        assertThat(refunded(paymentId)).isEqualTo(1600);
        HttpResponse<String> retry = refund(paymentId, 1600, requestId);
        assertThat(retry.statusCode()).isEqualTo(200);
        assertThat(refunded(paymentId)).isEqualTo(1600);
    }

    @Test
    void 起こし方5b_返事が返らず返金も済んでいない_同じrequest_idの再送で1回だけ返金される() throws Exception {
        String paymentId = paidPayment("R-0015", 1600);
        call("PUT", "/_test/payments/" + paymentId + "/refund-behavior", "{\"mode\":\"no_response_not_applied\"}");
        String requestId = UUID.randomUUID().toString();

        assertTimesOut(() -> refundWithTimeout(paymentId, 800, requestId, Duration.ofSeconds(1)));

        assertThat(refunded(paymentId)).isZero();
        assertThat(refund(paymentId, 800, requestId).statusCode()).isEqualTo(200);
        assertThat(refund(paymentId, 800, requestId).statusCode()).isEqualTo(200);
        assertThat(refunded(paymentId)).isEqualTo(800);
    }

    // ---- 手助け ----

    private String createPayment(String orderId, long amount) throws Exception {
        HttpResponse<String> res = call("POST", "/payments",
                "{\"order_id\":\"" + orderId + "\",\"amount\":" + amount + ",\"return_url\":\"http://app/r\"}");
        return json.readTree(res.body()).get("payment_id").asString();
    }

    private String paidPayment(String orderId, long amount) throws Exception {
        String paymentId = createPayment(orderId, amount);
        complete(paymentId, "{\"outcome\":\"succeeded\"}");
        return paymentId;
    }

    private void complete(String paymentId, String command) throws Exception {
        assertThat(call("POST", "/_test/payments/" + paymentId + "/complete", command).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> refund(String paymentId, long amount, String requestId) throws Exception {
        return refundWithTimeout(paymentId, amount, requestId, Duration.ofSeconds(10));
    }

    private HttpResponse<String> refundWithTimeout(String paymentId, long amount, String requestId, Duration timeout) throws Exception {
        String body = "{\"payment_id\":\"" + paymentId + "\",\"amount\":" + amount + ",\"request_id\":\"" + requestId + "\"}";
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/refunds")).timeout(timeout)
                .header("Content-Type", "application/json").POST(HttpRequest.BodyPublishers.ofString(body)).build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private String status(String paymentId) throws Exception {
        return json.readTree(call("GET", "/payments/" + paymentId, "").body()).get("status").asString();
    }

    private long refunded(String paymentId) throws Exception {
        return json.readTree(call("GET", "/payments/" + paymentId, "").body()).get("refunded_amount").asLong();
    }

    private static void assertTimesOut(Executable call) {
        org.junit.jupiter.api.Assertions.assertThrows(HttpTimeoutException.class, call);
    }

    private static List<LoggedRequest> awaitRequests(int count) {
        await().atMost(Duration.ofSeconds(10)).until(
                () -> RECEIVER.findAll(postRequestedFor(urlEqualTo("/webhooks/payment"))).size() >= count);
        return RECEIVER.findAll(postRequestedFor(urlEqualTo("/webhooks/payment")));
    }

    private static String independentHmacHex(byte[] body) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(body));
    }

    private HttpResponse<String> call(String method, String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .method(method, body.isEmpty() ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        return http.send(req, HttpResponse.BodyHandlers.ofString());
    }
}
