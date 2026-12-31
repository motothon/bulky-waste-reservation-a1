package jp.kakuu.bulkywaste.infrastructure;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalToJson;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.github.tomakehurst.wiremock.WireMockServer;
import java.time.Duration;
import java.util.UUID;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway.RefundResult;
import jp.kakuu.bulkywaste.infrastructure.payment.HttpPaymentGateway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** 決済会社の API との受け渡し（別紙4 の JSON の形、422、返事が返らないとき）。 */
class HttpPaymentGatewayTest {

    WireMockServer server;
    HttpPaymentGateway gateway;

    @BeforeEach
    void start() {
        server = new WireMockServer(wireMockConfig().dynamicPort());
        server.start();
        gateway = new HttpPaymentGateway(server.baseUrl(), Duration.ofSeconds(1), Duration.ofMillis(300));
    }

    @AfterEach
    void stop() {
        server.stop();
    }

    @Test
    void 支払を始めると別紙4の名前で送り_payment_idとpay_urlを受け取る() {
        server.stubFor(post("/payments")
                .withRequestBody(equalToJson("{\"order_id\":\"BW000001\",\"amount\":2000,\"return_url\":\"http://x/r/t\"}"))
                .willReturn(aResponse().withHeader("Content-Type", "application/json")
                        .withBody("{\"payment_id\":\"pay_1\",\"pay_url\":\"http://stub/pay/pay_1\"}")));
        assertThat(gateway.create("BW000001", 2000, "http://x/r/t"))
                .isEqualTo(new PaymentGateway.CreatedPayment("pay_1", "http://stub/pay/pay_1"));
    }

    @Test
    void 支払の照会はstatusとrefunded_amountを読む_つながらなければUnavailable() {
        server.stubFor(get("/payments/pay_1").willReturn(aResponse().withHeader("Content-Type", "application/json")
                .withBody("{\"status\":\"succeeded\",\"amount\":2000,\"refunded_amount\":400}")));
        assertThat(gateway.get("pay_1")).isEqualTo(new PaymentGateway.ProviderPayment("succeeded", 2000, 400));
        server.stubFor(get("/payments/pay_2").willReturn(aResponse().withStatus(500)));
        assertThatThrownBy(() -> gateway.get("pay_2")).isInstanceOf(PaymentGateway.UnavailableException.class);
    }

    @Test
    void 返金は成功_422は断られた_返事が無いか5xxなら結果不明() {
        UUID id = UUID.randomUUID();
        server.stubFor(post("/refunds").willReturn(aResponse().withHeader("Content-Type", "application/json")
                .withBody("{\"refund_id\":\"re_1\",\"status\":\"succeeded\"}")));
        assertThat(gateway.refund("pay_1", 400, id)).isEqualTo(new RefundResult.Succeeded("re_1"));
        server.verify(postRequestedFor(urlEqualTo("/refunds"))
                .withRequestBody(equalToJson("{\"payment_id\":\"pay_1\",\"amount\":400,\"request_id\":\"" + id + "\"}")));

        server.stubFor(post("/refunds").willReturn(aResponse().withStatus(422).withBody("refund exceeds paid amount")));
        assertThat(gateway.refund("pay_1", 400, id)).isInstanceOf(RefundResult.Rejected.class);

        server.stubFor(post("/refunds").willReturn(aResponse().withFixedDelay(2_000).withBody("{}")));
        assertThat(gateway.refund("pay_1", 400, id)).isInstanceOf(RefundResult.Unknown.class);

        server.stubFor(post("/refunds").willReturn(aResponse().withStatus(504)));
        assertThat(gateway.refund("pay_1", 400, id)).isInstanceOf(RefundResult.Unknown.class);
    }
}
