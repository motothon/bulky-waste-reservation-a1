package jp.kakuu.bulkywaste.application.mail;

import java.time.format.DateTimeFormatter;
import java.util.Locale;
import jp.kakuu.bulkywaste.application.reservation.Reservation;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;

/** 住民へ送るメールの文面（5.1）。 */
public final class Mails {

    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy年M月d日（E）", Locale.JAPANESE);
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("M月d日 H時mm分", Locale.JAPANESE).withZone(BusinessTime.ZONE);
    private static final String FOOTER = "\n\n架空市 環境部 資源循環課（このメールには返信できません）\n";

    private Mails() {
    }

    public static OutgoingMail applicationReceived(Reservation r, String confirmUrl) {
        return new OutgoingMail(r.email(), "【架空市】粗大ごみの申し込みを受け付けました（受付番号 " + r.receptionNo() + "）", """
                %s 様

                粗大ごみの収集の申し込みを受け付けました。まだ確定していません。
                次の確認の画面からクレジットカードで手数料をお支払いください。支払いが済むと申し込みが確定します。
                お支払いの期限 %s までにお支払いがない場合、申し込みは自動で取り消されます。

                受付番号: %s
                収集日: %s
                手数料: %,d 円
                確認の画面: %s

                確認の画面の URL はあなただけのものです。ほかの人に教えないでください。""".formatted(
                r.applicantName(), TIME.format(r.holdExpiresAt()), r.receptionNo(), DATE.format(r.collectionDate()), r.totalFeeYen(),
                confirmUrl) + FOOTER);
    }

    public static OutgoingMail paymentCompleted(Reservation r) {
        return new OutgoingMail(r.email(), "【架空市】粗大ごみの申し込みが確定しました（受付番号 " + r.receptionNo() + "）", """
                %s 様

                お支払いを確認し、申し込みが確定しました。

                受付番号: %s
                収集日: %s
                出す場所: %s
                金額: %,d 円

                収集日の朝8時30分までに、出す場所へお出しください。""".formatted(
                r.applicantName(), r.receptionNo(), DATE.format(r.collectionDate()), r.putOutPlace(), r.totalFeeYen()) + FOOTER);
    }

    public static OutgoingMail changed(Reservation r, String what, int refundYen) {
        return new OutgoingMail(r.email(), "【架空市】粗大ごみの申し込みを変更しました（受付番号 " + r.receptionNo() + "）", """
                %s 様

                申し込みを変更しました。

                受付番号: %s
                変わった内容: %s
                収集日: %s
                手数料: %,d 円
                返す金額: %,d 円%s""".formatted(r.applicantName(), r.receptionNo(), what, DATE.format(r.collectionDate()),
                r.totalFeeYen(), refundYen, refundYen > 0 ? "（カードへの返金が済んだら、あらためてお知らせします）" : "") + FOOTER);
    }

    public static OutgoingMail cancelled(Reservation r, int refundYen) {
        return new OutgoingMail(r.email(), "【架空市】粗大ごみの申し込みを取り消しました（受付番号 " + r.receptionNo() + "）", """
                %s 様

                次の申し込みを取り消しました。

                受付番号: %s
                収集日: %s
                返す金額: %,d 円%s""".formatted(r.applicantName(), r.receptionNo(), DATE.format(r.collectionDate()), refundYen,
                refundYen > 0 ? "（カードへの返金が済んだら、あらためてお知らせします）" : "") + FOOTER);
    }

    public static OutgoingMail refunded(Reservation r, int refundYen) {
        return new OutgoingMail(r.email(), "【架空市】手数料を返金しました（受付番号 " + r.receptionNo() + "）", """
                %s 様

                お支払いいただいたカードへ、次の金額を返金しました。

                受付番号: %s
                返した金額: %,d 円""".formatted(r.applicantName(), r.receptionNo(), refundYen) + FOOTER);
    }
}
