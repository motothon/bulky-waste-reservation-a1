package jp.kakuu.bulkywaste.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import jp.kakuu.bulkywaste.application.mail.MailSendResult;
import jp.kakuu.bulkywaste.application.mail.OutgoingMail;
import jp.kakuu.bulkywaste.infrastructure.mail.SmtpMailGateway;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** メールのテストスタブ（Mailpit）へ実際に送り、届いた中身と送信失敗を観測する。 */
@Testcontainers
class SmtpMailGatewayTest {

    static final String MAILPIT_IMAGE = "axllent/mailpit:v1.35.1";

    @Container
    static final GenericContainer<?> MAILPIT = new GenericContainer<>(MAILPIT_IMAGE)
            .withEnv("MP_ENABLE_CHAOS", "true")
            .withExposedPorts(1025, 8025);

    private final HttpClient http = HttpClient.newHttpClient();
    private SmtpMailGateway gateway;

    @BeforeEach
    void setUp() throws Exception {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost(MAILPIT.getHost());
        sender.setPort(MAILPIT.getMappedPort(1025));
        sender.setDefaultEncoding("UTF-8");
        gateway = new SmtpMailGateway(sender, "noreply@city.example.jp");
        api("DELETE", "/api/v1/messages", "");
        setRecipientFailure(0);
    }

    @AfterEach
    void tearDown() throws Exception {
        setRecipientFailure(0);
    }

    @Test
    void 送ったメールを試験から取り出して中身を確かめられる() throws Exception {
        MailSendResult result = gateway.send(new OutgoingMail("taro@example.jp", "【架空市】お申し込みを受け付けました", "受付番号 R-0001"));

        assertThat(result).isInstanceOf(MailSendResult.Sent.class);
        String list = api("GET", "/api/v1/messages", "");
        assertThat(list).contains("\"messages_count\":1").contains("【架空市】お申し込みを受け付けました").contains("taro@example.jp");
        String id = list.replaceAll("(?s).*\"ID\":\"([^\"]+)\".*", "$1");
        assertThat(api("GET", "/api/v1/message/" + id, "")).contains("受付番号 R-0001");
    }

    @Test
    void 送信失敗を選んで起こすと失敗として返り_メールは届かない() throws Exception {
        setRecipientFailure(100);

        MailSendResult result = gateway.send(new OutgoingMail("taro@example.jp", "件名", "本文"));

        assertThat(result).isInstanceOfSatisfying(MailSendResult.Failed.class,
                f -> assertThat(f.errorMessage()).contains("451"));
        assertThat(api("GET", "/api/v1/messages", "")).contains("\"messages_count\":0");
    }

    private void setRecipientFailure(int probability) throws Exception {
        api("PUT", "/api/v1/chaos", "{\"Recipient\":{\"ErrorCode\":451,\"Probability\":" + probability + "}}");
    }

    private String api(String method, String path, String body) throws Exception {
        URI uri = URI.create("http://" + MAILPIT.getHost() + ":" + MAILPIT.getMappedPort(8025) + path);
        HttpRequest request = HttpRequest.newBuilder(uri)
                .header("Content-Type", "application/json")
                .method(method, body.isEmpty() ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).as(method + " " + path).isBetween(200, 299);
        return response.body();
    }
}
