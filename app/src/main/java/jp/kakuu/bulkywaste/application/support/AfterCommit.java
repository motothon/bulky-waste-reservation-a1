package jp.kakuu.bulkywaste.application.support;

import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 取引が確定してから外へ出す（メール・返金の送信）。取り消された取引の分は送らない。
 * 送るのは裏の 1 本の作業スレッドで、受け付けた順に行う。画面の応答を SMTP や決済会社の待ちで遅らせず、
 * 取引の後始末の途中で 2 本目の DB 接続を取りにいって接続を使い切ることもない（20 人同時の試験で見つけた）。
 * 送る前に止まった返金は、送り直しの処理（REQUESTED を探す）が拾う。
 */
@Component
public class AfterCommit implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(AfterCommit.class);

    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "after-commit");
        t.setDaemon(true);
        return t;
    });
    private final AtomicInteger pending = new AtomicInteger();

    public void run(Runnable action) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            submit(action);
            return;
        }
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                submit(action);
            }
        });
    }

    private void submit(Runnable action) {
        pending.incrementAndGet();
        worker.execute(() -> {
            try {
                action.run();
            } catch (RuntimeException e) {
                LOG.error("取引の確定後の処理に失敗しました", e);
            } finally {
                if (pending.decrementAndGet() == 0) {
                    synchronized (this) {
                        notifyAll();
                    }
                }
            }
        });
    }

    /** 積まれた処理が終わるまで待つ（試験と停止のとき）。 */
    public synchronized boolean awaitIdle(Duration max) throws InterruptedException {
        long until = System.nanoTime() + max.toNanos();
        while (pending.get() > 0) {
            long left = until - System.nanoTime();
            if (left <= 0) {
                return false;
            }
            wait(Math.max(1, left / 1_000_000));
        }
        return true;
    }

    @Override
    public void close() throws InterruptedException {
        awaitIdle(Duration.ofSeconds(10));
        worker.shutdown();
    }
}
