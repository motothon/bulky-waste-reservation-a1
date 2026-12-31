package jp.kakuu.bulkywaste.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.LocalDate;
import java.util.Map;
import jp.kakuu.bulkywaste.support.BusinessTest;
import org.junit.jupiter.api.Test;
import org.springframework.test.web.servlet.MvcResult;

/** 業者の収集リストと結果の登録（3.5・K-4・U-13）を、ログインした業者の画面から確かめる。 */
class VendorCollectionTest extends BusinessTest {

    static final LocalDate MAY10 = LocalDate.of(2027, 5, 10);  // 西（月）
    static final LocalDate MAY11 = LocalDate.of(2027, 5, 11);  // 東（火）
    static final LocalDate MAY14 = LocalDate.of(2027, 5, 14);  // 東（金）= 5/7 の 7 日先
    static final LocalDate MAY18 = LocalDate.of(2027, 5, 18);  // 東（火）= 5/7 の 11 日先

    long confirmed(int town, LocalDate date, String name) throws Exception {
        var a = new jp.kakuu.bulkywaste.application.reservation.ReservationService.Application(town, date, Map.of(CHAIR, 1, CHEST, 1),
                name, "9-9", "080-1111-2222", "secret-mail@example.jp", "門の横");
        long id = reservations.apply(a, jp.kakuu.bulkywaste.application.support.Actor.resident()).id();
        settle();
        pay(id, "succeeded");
        return id;
    }

    String page(String vendor) throws Exception {
        return mvc.perform(get("/vendor/collections").with(user(account(vendor)))).andReturn().getResponse().getContentAsString();
    }

    MvcResult record(String vendor, long id, String result) throws Exception {
        return mvc.perform(post("/vendor/collections/" + id + "/result").param("result", result).with(csrf()).with(user(account(vendor))))
                .andReturn();
    }

    void markPasswordsChanged() {
        jdbc.update("UPDATE user_account SET password_change_required = false");
    }

    @Test
    void 自社の地区の今日から7日先までの確定分だけが出て_メールアドレスと金額は出ない() throws Exception {
        markPasswordsChanged();
        settle();
        clock.setJst("2027-04-26T10:00:00");
        confirmed(ASAHI, MAY7, "東の五月七日");
        confirmed(ASAHI, MAY14, "東の七日先");
        confirmed(ASAHI, MAY18, "東の十一日先");
        confirmed(KAWAKAMI, MAY10, "西の人");
        apply(ASAHI, MAY11, Map.of(CHAIR, 1));                                 // 支払待ちは出さない
        settle();
        clock.setJst("2027-05-07T08:00:00");

        String east = page("vendor-east");
        assertThat(east).contains("東の五月七日", "東の七日先", "朝日町9-9", "080-1111-2222", "門の横", "いす 1個", "たんす 1個")
                .doesNotContain("東の十一日先", "西の人", "架空 太郎")
                .doesNotContain("secret-mail@example.jp", "1,600", "1600");
        assertThat(page("vendor-west")).contains("西の人").doesNotContain("東の五月七日");
    }

    @Test
    void 結果は収集日の当日だけ登録でき_当日のうちなら直せる_翌日0時からはできない() throws Exception {
        markPasswordsChanged();
        settle();
        clock.setJst("2027-04-26T10:00:00");
        long id = confirmed(ASAHI, MAY7, "東の人");

        settle();
        clock.setJst("2027-05-06T23:59:59");
        assertThat(record("vendor-east", id, "COLLECTED").getResponse().getStatus()).isEqualTo(409);
        settle();
        clock.setJst("2027-05-07T09:00:00");
        assertThat(record("vendor-east", id, "NOT_PUT_OUT").getResponse().getStatus()).isEqualTo(302);
        settle();
        clock.setJst("2027-05-07T23:59:59");
        assertThat(record("vendor-east", id, "COLLECTED").getResponse().getStatus()).isEqualTo(302);
        settle();
        clock.setJst("2027-05-08T00:00:00");
        assertThat(record("vendor-east", id, "NOT_PUT_OUT").getResponse().getStatus()).isEqualTo(409);

        assertThat(jdbc.queryForObject("SELECT collection_result FROM reservation WHERE id = ?", String.class, id)).isEqualTo("COLLECTED");
        assertThat(jdbc.queryForList("SELECT detail->>'before' || '>' || (detail->>'after') FROM audit_log"
                + " WHERE action = 'COLLECTION_RESULT_RECORDED' AND actor_type = 'VENDOR' ORDER BY id", String.class))
                .containsExactly(null, "NOT_PUT_OUT>COLLECTED");
        assertThat(refunds(id)).isEmpty();   // 出ていなかったと登録しても自動で返金しない（Q-7）
    }

    @Test
    void ほかの地区の申込には結果を登録できず_有るかどうかも分からない() throws Exception {
        markPasswordsChanged();
        settle();
        clock.setJst("2027-04-26T10:00:00");
        long east = confirmed(ASAHI, MAY7, "東の人");
        settle();
        clock.setJst("2027-05-07T09:00:00");
        assertThat(record("vendor-west", east, "COLLECTED").getResponse().getStatus()).isEqualTo(404);
        assertThat(record("vendor-west", 999_999, "COLLECTED").getResponse().getStatus()).isEqualTo(404);
        assertThat(record("vendor-east", east, "BROKEN").getResponse().getStatus()).isEqualTo(400);
    }

    @Test
    void 業者は職員の画面を開けず_職員は業者の画面を開けない() throws Exception {
        markPasswordsChanged();
        assertThat(mvc.perform(get("/staff/reservations").with(user(account("vendor-east")))).andReturn().getResponse().getStatus())
                .isEqualTo(403);
        assertThat(mvc.perform(get("/vendor/collections").with(user(account("staff01")))).andReturn().getResponse().getStatus())
                .isEqualTo(403);
    }
}
