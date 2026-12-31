package jp.kakuu.bulkywaste.flow;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import jp.kakuu.bulkywaste.support.BusinessTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.web.server.LocalServerPort;

/**
 * 同時に 20 人が使っても待たされない（6 章）。20 人が同時に申込の画面を開き、同時に送る。
 * 本物の HTTP（組み込みの Tomcat）と実 DB を通し、全員が受け付けられ、1 回の送信が 2 秒以内に返ることを確かめる。
 */
class ConcurrentUsersTest extends BusinessTest {

    static final int USERS = 20;
    static final Pattern CSRF = Pattern.compile("name=\"_csrf\" value=\"([^\"]+)\"");

    @LocalServerPort
    int port;

    record Outcome(int status, long millis) {
    }

    Outcome oneUser(CyclicBarrier together, int n) throws Exception {
        HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).cookieHandler(new CookieManager())
                .followRedirects(HttpClient.Redirect.NEVER).build();
        String base = "http://localhost:" + port;
        String page = http.send(HttpRequest.newBuilder(URI.create(base + "/apply?townId=1")).build(),
                HttpResponse.BodyHandlers.ofString()).body();
        Matcher m = CSRF.matcher(page);
        assertThat(m.find()).isTrue();
        String form = "_csrf=" + enc(m.group(1)) + "&townId=1&collectionDate=2027-05-07&qty%5B1%5D=1&applicantName=" + enc("同時 " + n)
                + "&address=1-1&phone=090-0000-" + String.format("%04d", n) + "&email=u" + n + "%40example.jp&putOutPlace=" + enc("玄関前");
        together.await();
        long start = System.nanoTime();
        HttpResponse<String> res = http.send(HttpRequest.newBuilder(URI.create(base + "/apply"))
                .header("Content-Type", "application/x-www-form-urlencoded").POST(HttpRequest.BodyPublishers.ofString(form)).build(),
                HttpResponse.BodyHandlers.ofString());
        return new Outcome(res.statusCode(), (System.nanoTime() - start) / 1_000_000);
    }

    static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }

    @Test
    void 同時に20人が申し込んでも全員が受け付けられ_待たされない() throws Exception {
        CyclicBarrier together = new CyclicBarrier(USERS);
        ExecutorService pool = Executors.newFixedThreadPool(USERS);
        List<Future<Outcome>> futures = new ArrayList<>();
        for (int i = 0; i < USERS; i++) {
            int n = i;
            futures.add(pool.submit(() -> oneUser(together, n)));
        }
        List<Outcome> outcomes = new ArrayList<>();
        for (Future<Outcome> f : futures) {
            outcomes.add(f.get());
        }
        pool.shutdown();
        long max = outcomes.stream().mapToLong(Outcome::millis).max().orElseThrow();
        System.out.println("20 人同時の申込の応答時間（ミリ秒）: " + outcomes.stream().map(Outcome::millis).sorted().toList());

        assertThat(outcomes).allSatisfy(o -> assertThat(o.status()).isEqualTo(302));
        assertThat(slot(1, MAY7)).containsExactly(USERS, USERS);
        assertThat(max).isLessThan(2_000);
    }
}
