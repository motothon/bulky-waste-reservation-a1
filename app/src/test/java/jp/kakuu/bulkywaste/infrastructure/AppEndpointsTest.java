package jp.kakuu.bulkywaste.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.RestClient;

/** 起動したアプリに HTTP で問い合わせて、健康確認・指定日時・公開範囲を確かめる。 */
@IntegrationTest
class AppEndpointsTest {

    @LocalServerPort
    int port;

    private RestClient client() {
        return RestClient.builder().baseUrl("http://localhost:" + port)
                .defaultStatusHandler(s -> true, (req, res) -> { })
                .build();
    }

    @Test
    void 健康確認はDBを含めてUP() {
        var res = client().get().uri("/actuator/health").retrieve().toEntity(String.class);
        assertThat(res.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(res.getBody()).contains("\"status\":\"UP\"");
    }

    @Test
    void 指定した日時がアプリの現在日時になる() {
        var body = client().get().uri("/api/clock").retrieve().body(String.class);
        assertThat(body).contains("\"now\":\"2027-04-28T16:59+09:00\"").contains("Asia/Tokyo");
    }

    @Test
    void 職員の画面は未ログインならログイン画面へ_決めていない場所は拒否する() {
        var staff = client().get().uri("/staff/reservations").retrieve().toEntity(String.class);
        assertThat(staff.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(staff.getHeaders().getLocation()).hasPath("/login");
        var unknown = client().get().uri("/internal/anything").retrieve().toEntity(String.class);
        // 未ログインはログイン画面へ回され、中身は返らない
        assertThat(unknown.getStatusCode()).isEqualTo(HttpStatus.FOUND);
        assertThat(unknown.getHeaders().getLocation()).hasPath("/login");
    }
}
