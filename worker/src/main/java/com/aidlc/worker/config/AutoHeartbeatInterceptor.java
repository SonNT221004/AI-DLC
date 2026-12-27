package com.aidlc.worker.config;

import io.temporal.activity.ActivityExecutionContext;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptor;
import io.temporal.common.interceptors.ActivityInboundCallsInterceptorBase;
import io.temporal.common.interceptors.WorkerInterceptorBase;
import java.time.Duration;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Heartbeat định kỳ cho mọi activity có {@code HeartbeatTimeout}, trong lúc activity đang chạy.
 *
 * <p>Mục đích: worker chết giữa chừng (kill, OOM, mất máy) thì Temporal phát hiện sau {@code HeartbeatTimeout}
 * (30 giây) và giao lại activity cho worker khác, thay vì chờ hết {@code StartToCloseTimeout} (tới 30 phút
 * với bước agent). Code activity không cần tự gọi heartbeat (D-M9.3).
 *
 * <p>Heartbeat không mang details; activity tự heartbeat có details (PUBLISH) vẫn gọi được, giá trị cuối cùng
 * là của lần gọi sau cùng. Không activity nào đọc lại heartbeat details khi retry.
 */
public final class AutoHeartbeatInterceptor extends WorkerInterceptorBase {

    private static final Duration MAX_INTERVAL = Duration.ofSeconds(5);

    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "activity-auto-heartbeat");
        // Daemon, dùng chung cả process (một instance tĩnh): không cần tắt.
        t.setDaemon(true);
        return t;
    });

    @Override
    public ActivityInboundCallsInterceptor interceptActivity(ActivityInboundCallsInterceptor next) {
        return new ActivityInboundCallsInterceptorBase(next) {
            private ActivityExecutionContext context;

            @Override
            public void init(ActivityExecutionContext context) {
                this.context = context;
                super.init(context);
            }

            @Override
            public ActivityOutput execute(ActivityInput input) {
                Duration timeout = context.getInfo().getHeartbeatTimeout();
                if (timeout == null || timeout.isZero() || timeout.isNegative()) {
                    return super.execute(input);
                }
                long every = Math.max(100, Math.min(MAX_INTERVAL.toMillis(), timeout.toMillis() / 3));
                ActivityExecutionContext ctx = context;
                ScheduledFuture<?> ticker = scheduler.scheduleAtFixedRate(() -> {
                    try {
                        ctx.heartbeat(null);
                    } catch (RuntimeException ignored) {
                        // Bị hủy / hết hạn: activity tự kết thúc, kết quả bị bỏ (ABANDON, D-M6.8).
                    }
                }, every, every, TimeUnit.MILLISECONDS);
                try {
                    return super.execute(input);
                } finally {
                    ticker.cancel(false);
                }
            }
        };
    }
}
