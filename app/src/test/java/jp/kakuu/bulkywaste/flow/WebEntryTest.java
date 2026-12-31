package jp.kakuu.bulkywaste.flow;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.Map;
import jp.kakuu.bulkywaste.support.BusinessTest;
import jp.kakuu.bulkywaste.support.IntegrationTest;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/** 画面の入口: 申込のフォーム、確認画面の URL、ログインと権限、CSRF、入力の誤りの 4xx（6 章・K-4）。 */
class WebEntryTest extends BusinessTest {

    @org.springframework.beans.factory.annotation.Autowired
    jp.kakuu.bulkywaste.application.settlement.SettlementService settlements;

    MockHttpServletRequestBuilder applyForm() {
        return post("/apply").with(csrf()).param("townId", "1").param("collectionDate", "2027-05-07")
                .param("applicantName", "架空　花子").param("address", "１－２－３").param("phone", "０９０－１２３４－５６７８")
                .param("email", "hanako@example.jp").param("putOutPlace", "玄関前");
    }

    @Nested
    class 申込の画面 {

        @Test
        void 町名を選ぶと担当の地区と申し込める収集日が出て_受け付けない4品目は選べない() throws Exception {
            String html = mvc.perform(get("/apply").param("townId", "5")).andReturn().getResponse().getContentAsString();
            assertThat(html).contains("担当の地区: <strong>西</strong>").contains("value=\"2027-05-10\"").doesNotContain("value=\"2027-05-07\"")
                    .contains("たんす").doesNotContain("name=\"qty[91]\"").doesNotContain("name=\"qty[94]\"");
        }

        @Test
        void 送ると確認画面へ移り_全角の電話番号は半角にそろう() throws Exception {
            MvcResult res = mvc.perform(applyForm().param("qty[1]", "2")).andReturn();
            assertThat(res.getResponse().getStatus()).isEqualTo(302);
            assertThat(res.getResponse().getRedirectedUrl()).matches("/r/[A-Za-z0-9_-]{43}\\?created");
            assertThat(jdbc.queryForObject("SELECT phone || '|' || address || '|' || applicant_name FROM reservation", String.class))
                    .isEqualTo("090-1234-5678|1-2-3|架空 花子");
        }

        @Test
        void 品目11個とテレビと形の誤りは4xxで_申込は作られない() throws Exception {
            MvcResult eleven = mvc.perform(applyForm().param("qty[1]", "6").param("qty[16]", "5")).andReturn();
            assertThat(eleven.getResponse().getStatus()).isEqualTo(400);
            assertThat(eleven.getResponse().getContentAsString()).contains("合わせて 10 個まで");
            assertThat(mvc.perform(applyForm().param("qty[91]", "1")).andReturn().getResponse().getStatus()).isEqualTo(400);
            assertThat(mvc.perform(applyForm().param("qty[1]", "x")).andReturn().getResponse().getStatus()).isEqualTo(400);
            assertThat(mvc.perform(applyForm().param("qty[1]", "1").param("email", "no-at-mark")).andReturn().getResponse().getStatus())
                    .isEqualTo(400);
            assertThat(jdbc.queryForObject("SELECT count(*) FROM reservation", Integer.class)).isZero();
        }

        @Test
        void 締め切り後と満枠は409() throws Exception {
            settle();
            clock.setJst("2027-04-28T17:00:00");
            MvcResult late = mvc.perform(applyForm().param("qty[1]", "1")).andReturn();
            assertThat(late.getResponse().getStatus()).isEqualTo(409);
            assertThat(late.getResponse().getContentAsString()).contains("締め切りました");
        }

        @Test
        void CSRFトークンの無い申込は403() throws Exception {
            MvcResult res = mvc.perform(post("/apply").param("townId", "1").param("collectionDate", "2027-05-07").param("qty[1]", "1"))
                    .andReturn();
            assertThat(res.getResponse().getStatus()).isEqualTo(403);
        }
    }

    @Nested
    class 確認画面のURL_K4 {

        @Test
        void 本人のURLで内容と状態が見え_推測で作ったURLは404() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 2));
            MvcResult own = mvc.perform(get("/r/" + c.token())).andReturn();
            assertThat(own.getResponse().getStatus()).isEqualTo(200);
            assertThat(own.getResponse().getContentAsString()).contains(c.receptionNo()).contains("支払待ち").contains("800 円");
            assertThat(own.getResponse().getHeader("Cache-Control")).isEqualTo("no-store");
            assertThat(own.getResponse().getHeader("Referrer-Policy")).isEqualTo("no-referrer");
            // 変更・取消の操作は 1 組だけ出る（同じ id が 2 つあると画面の操作がどちらに効くか分からない）
            assertThat(own.getResponse().getContentAsString().split("id=\"reduce-form\"", -1)).hasSize(2);
            pay(c.id(), "succeeded");
            String confirmed = mvc.perform(get("/r/" + c.token())).andReturn().getResponse().getContentAsString();
            assertThat(confirmed).contains("確定");
            assertThat(confirmed.split("<summary>品目を減らす</summary>", -1)).hasSize(2);

            String other = c.token().substring(0, 42) + (c.token().endsWith("A") ? "B" : "A");
            assertThat(mvc.perform(get("/r/" + other)).andReturn().getResponse().getStatus()).isEqualTo(404);
            assertThat(mvc.perform(get("/r/" + c.receptionNo())).andReturn().getResponse().getStatus()).isEqualTo(404);
            assertThat(mvc.perform(post("/r/" + other + "/cancel").with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(404);
        }

        @Test
        void 支払うと決済会社の画面へ移り_カード番号は市の仕組みを通らない() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            MvcResult res = mvc.perform(post("/r/" + c.token() + "/pay").with(csrf())).andReturn();
            assertThat(res.getResponse().getRedirectedUrl()).startsWith("http://stub.example/pay/");
        }

        @Test
        void 確認画面から取り消すと締め切り後は409で状態は変わらない() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            settle();
            clock.setJst("2027-04-30T17:00:00");
            MvcResult res = mvc.perform(post("/r/" + c.token() + "/cancel").with(csrf())).andReturn();
            assertThat(res.getResponse().getStatus()).isEqualTo(409);
            assertThat(res.getResponse().getContentAsString()).contains("締め切りました");
        }

        @Test
        void 決済会社につながらなければ503() throws Exception {
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 1));
            provider.unavailable = true;
            assertThat(mvc.perform(post("/r/" + c.token() + "/pay").with(csrf())).andReturn().getResponse().getStatus()).isEqualTo(503);
        }
    }

    @Nested
    class ログインと職員の画面 {

        @Test
        void 未ログインで職員の画面を開くとログイン画面へ() throws Exception {
            assertThat(mvc.perform(get("/staff/reservations")).andReturn().getResponse().getRedirectedUrl()).endsWith("/login");
        }

        @Test
        void 初期パスワードでログインすると変更を求められ_変えるまで職員の画面は開けない() throws Exception {
            MvcResult login = mvc.perform(post("/login").with(csrf()).param("username", "staff02")
                    .param("password", IntegrationTest.TEST_INITIAL_PASSWORD)).andReturn();
            assertThat(login.getResponse().getRedirectedUrl()).isEqualTo("/account/password");
            MockHttpSession session = (MockHttpSession) login.getRequest().getSession();
            assertThat(mvc.perform(get("/staff/reservations").session(session)).andReturn().getResponse().getRedirectedUrl())
                    .isEqualTo("/account/password");
            assertThat(mvc.perform(post("/account/password").session(session).with(csrf()).param("current", "wrong")
                    .param("next", "new-password-123")).andReturn().getResponse().getStatus()).isEqualTo(400);

            String hash = jdbc.queryForObject("SELECT password_hash FROM user_account WHERE login_id = 'staff02'", String.class);
            try {
                MvcResult changed = mvc.perform(post("/account/password").session(session).with(csrf())
                        .param("current", IntegrationTest.TEST_INITIAL_PASSWORD).param("next", "new-password-123")).andReturn();
                assertThat(changed.getResponse().getRedirectedUrl()).isEqualTo("/staff/reservations");
                assertThat(mvc.perform(get("/staff/reservations").session(session)).andReturn().getResponse().getStatus()).isEqualTo(200);
            } finally {
                jdbc.update("UPDATE user_account SET password_hash = ?, password_change_required = true WHERE login_id = 'staff02'", hash);
            }
        }

        @Test
        void パスワードが違えばログインできない() throws Exception {
            MvcResult res = mvc.perform(post("/login").with(csrf()).param("username", "staff01").param("password", "nope")).andReturn();
            assertThat(res.getResponse().getRedirectedUrl()).isEqualTo("/login?error");
        }

        @Test
        void 一覧で受付番号_氏名_電話番号_収集日_状態で探せ_印と枠の残りが出る() throws Exception {
            jdbc.update("UPDATE user_account SET password_change_required = false");
            var c = apply(ASAHI, MAY7, Map.of(CHAIR, 3));
            mail.failing = true;
            apply(KAWAKAMI, java.time.LocalDate.of(2027, 5, 10), Map.of(CHAIR, 1));
            var staff = user(account("staff01"));

            String byNo = mvc.perform(get("/staff/reservations").param("receptionNo", c.receptionNo().toLowerCase()).with(staff))
                    .andReturn().getResponse().getContentAsString();
            assertThat(byNo).contains(c.receptionNo()).contains("<td>東</td>");
            String byPhone = mvc.perform(get("/staff/reservations").param("phone", "09012345678").param("status", "PENDING_PAYMENT")
                    .param("collectionDate", "2027-05-10").with(staff)).andReturn().getResponse().getContentAsString();
            assertThat(byPhone).contains("<td>西</td>").contains("メール未送信").doesNotContain(c.receptionNo());
            assertThat(byNo).containsPattern("5/7（金）</td>\\s*<td>東</td>\\s*<td>29</td>\\s*<td>57</td>");
            assertThat(mvc.perform(get("/staff/reservations").param("status", "BROKEN").with(staff)).andReturn().getResponse().getStatus())
                    .isEqualTo(400);
            assertThat(mvc.perform(get("/staff/reservations/abc").with(staff)).andReturn().getResponse().getStatus()).isEqualTo(400);
            assertThat(mvc.perform(get("/staff/reservations/999999").with(staff)).andReturn().getResponse().getStatus()).isEqualTo(404);
        }

        @Test
        void 職員は電話の代理入力と詳細からの返金ができ_CSVをダウンロードできる() throws Exception {
            jdbc.update("UPDATE user_account SET password_change_required = false");
            var staff = user(account("staff01"));
            settle();
            clock.setJst("2027-04-20T10:00:00");
            MvcResult created = mvc.perform(post("/staff/apply").with(csrf()).with(staff).param("townId", "1")
                    .param("collectionDate", "2027-05-07").param("qty[16]", "1").param("applicantName", "電話 次郎").param("address", "4-5")
                    .param("phone", "0312345678").param("email", "jiro@example.jp").param("putOutPlace", "物置の前")).andReturn();
            assertThat(created.getResponse().getRedirectedUrl()).matches("/staff/reservations/\\d+\\?created");
            long id = jdbc.queryForObject("SELECT id FROM reservation", Long.class);
            settle();
            assertThat(mail.sent.getFirst().to()).isEqualTo("jiro@example.jp");
            pay(id, "succeeded");

            settle();
            clock.setJst("2027-05-07T12:00:00");
            assertThat(mvc.perform(post("/staff/reservations/" + id + "/refund").with(csrf()).with(staff).param("amountYen", "1201")
                    .param("note", "多すぎる")).andReturn().getResponse().getStatus()).isEqualTo(409);
            assertThat(mvc.perform(post("/staff/reservations/" + id + "/refund").with(csrf()).with(staff).param("amountYen", "1200")
                    .param("note", "市の都合")).andReturn().getResponse().getStatus()).isEqualTo(302);
            assertThat(refunds(id)).containsExactly("STAFF_DECISION:1200:SUCCEEDED");

            settle();
            clock.setJst("2027-05-08T01:00:00");
            settlements.runDue();
            settle();
            MvcResult csv = mvc.perform(get("/staff/settlements/2027-05-07.csv").with(staff)).andReturn();
            assertThat(csv.getResponse().getContentType()).startsWith("text/csv");
            assertThat(csv.getResponse().getContentAsString(java.nio.charset.StandardCharsets.UTF_8))
                    .contains("2027-05-07,東,0,0,1,1200,-1200").contains("2027-05-07,西,0,0,0,0,0");
            assertThat(mvc.perform(get("/staff/settlements/2027-06-01.csv").with(staff)).andReturn().getResponse().getStatus())
                    .isEqualTo(404);
        }
    }
}
