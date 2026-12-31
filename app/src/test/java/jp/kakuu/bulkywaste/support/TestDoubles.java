package jp.kakuu.bulkywaste.support;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentLinkedDeque;
import jp.kakuu.bulkywaste.application.mail.MailGateway;
import jp.kakuu.bulkywaste.application.mail.MailSendResult;
import jp.kakuu.bulkywaste.application.mail.OutgoingMail;
import jp.kakuu.bulkywaste.application.payment.PaymentGateway;
import jp.kakuu.bulkywaste.domain.calendar.BusinessTime;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/**
 * 結合試験で外側の世界を差し替える: 進められる時計、決済会社（別紙4 の起こし方を選べる）、メールの送信口。
 * 決済会社そのものの HTTP の形は、HttpPaymentGatewayTest（WireMock）と決済スタブの契約試験で別に確かめる。
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestDoubles {

    public static final Instant DEFAULT_NOW = OffsetDateTime.parse("2027-04-28T16:59:00+09:00").toInstant();

    @Bean
    @Primary
    public MutableClock testClock() {
        return new MutableClock();
    }

    @Bean
    @Primary
    public FakePaymentProvider fakePaymentProvider() {
        return new FakePaymentProvider();
    }

    @Bean
    @Primary
    public FakeMail fakeMail() {
        return new FakeMail();
    }

    /** 試験から「今」を動かせる時計。 */
    public static final class MutableClock extends Clock {

        private volatile Instant now = DEFAULT_NOW;

        public void set(Instant instant) {
            now = instant;
        }

        /** 日本時間の壁時計で指定する（例: 2027-04-28T16:59:59）。 */
        public void setJst(String localDateTime) {
            now = OffsetDateTime.parse(localDateTime + "+09:00").toInstant();
        }

        public void reset() {
            now = DEFAULT_NOW;
        }

        @Override
        public ZoneId getZone() {
            return BusinessTime.ZONE;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return Clock.fixed(now, zone);
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /** 決済会社の代わり。支払の状態を試験から決め、返金の返事を選べる（成功・422・返事なしで済む／済まない）。 */
    public static final class FakePaymentProvider implements PaymentGateway {

        public enum RefundMode { NORMAL, NO_RESPONSE_APPLIED, NO_RESPONSE_NOT_APPLIED, REJECT_422 }

        public static final class Payment {
            public final String id;
            public final long amount;
            public volatile String status = "pending";
            public volatile long refunded;

            Payment(String id, long amount) {
                this.id = id;
                this.amount = amount;
            }
        }

        public final Map<String, Payment> payments = new HashMap<>();
        public final Map<UUID, Long> appliedRefunds = new HashMap<>();
        public final List<String> refundCalls = new ArrayList<>();
        public final Deque<RefundMode> nextRefunds = new ConcurrentLinkedDeque<>();
        public volatile boolean unavailable;

        public synchronized void reset() {
            payments.clear();
            appliedRefunds.clear();
            refundCalls.clear();
            nextRefunds.clear();
            unavailable = false;
        }

        @Override
        public synchronized CreatedPayment create(String orderId, int amountYen, String returnUrl) {
            if (unavailable) {
                throw new UnavailableException("down", null);
            }
            String id = "pay_" + UUID.randomUUID().toString().replace("-", "");
            payments.put(id, new Payment(id, amountYen));
            return new CreatedPayment(id, "http://stub.example/pay/" + id);
        }

        @Override
        public synchronized ProviderPayment get(String providerPaymentId) {
            if (unavailable) {
                throw new UnavailableException("down", null);
            }
            Payment p = payments.get(providerPaymentId);
            if (p == null) {
                throw new UnavailableException("unknown payment", null);
            }
            return new ProviderPayment(p.status, p.amount, p.refunded);
        }

        public synchronized void complete(String providerPaymentId, String status) {
            payments.get(providerPaymentId).status = status;
        }

        @Override
        public synchronized RefundResult refund(String providerPaymentId, int amountYen, UUID requestId) {
            refundCalls.add(requestId.toString());
            if (appliedRefunds.containsKey(requestId)) {
                return new RefundResult.Succeeded("re_" + requestId);
            }
            Payment p = payments.get(providerPaymentId);
            RefundMode mode = nextRefunds.isEmpty() ? RefundMode.NORMAL : nextRefunds.poll();
            if (mode == RefundMode.REJECT_422 || amountYen > p.amount - p.refunded) {
                return new RefundResult.Rejected(422, "refund exceeds paid amount");
            }
            if (mode == RefundMode.NO_RESPONSE_NOT_APPLIED) {
                return new RefundResult.Unknown("timeout");
            }
            appliedRefunds.put(requestId, (long) amountYen);
            p.refunded += amountYen;
            return mode == RefundMode.NO_RESPONSE_APPLIED
                    ? new RefundResult.Unknown("timeout") : new RefundResult.Succeeded("re_" + requestId);
        }
    }

    /** メールの送信口の代わり。送ったメールを残し、失敗させられる。 */
    public static final class FakeMail implements MailGateway {

        public final List<OutgoingMail> sent = new java.util.concurrent.CopyOnWriteArrayList<>();
        public volatile boolean failing;

        public void reset() {
            sent.clear();
            failing = false;
        }

        @Override
        public MailSendResult send(OutgoingMail mail) {
            if (failing) {
                return new MailSendResult.Failed("451 temporary failure");
            }
            sent.add(mail);
            return new MailSendResult.Sent();
        }
    }
}
