package dev.liequan.smoke;

import com.sun.management.ThreadMXBean;

import java.lang.management.ManagementFactory;
import java.util.Locale;

/** Test-only counters. Two samples per measured window, never in the timed tick loop. */
final class ServerMetrics {
    private static final ThreadMXBean THREAD = (ThreadMXBean) ManagementFactory.getThreadMXBean();
    private long wall, cpu, bytes;

    void start() {
        if (!THREAD.isThreadCpuTimeSupported() || !THREAD.isThreadAllocatedMemorySupported()) {
            throw new AssertionError("Thread statistics unavailable");
        }
        cpu = THREAD.getCurrentThreadCpuTime();
        bytes = THREAD.getCurrentThreadAllocatedBytes();
        wall = System.nanoTime();
    }

    void finish(String phase, int samples) {
        long duration = System.nanoTime() - wall;
        long allocated = THREAD.getCurrentThreadAllocatedBytes() - bytes;
        long busy = THREAD.getCurrentThreadCpuTime() - cpu;
        System.out.printf(Locale.ROOT, "TLM_METRIC %s n=%d cpuUs=%.3f bytes=%.1f wallUs=%.3f%n",
                phase, samples, busy / (samples * 1e3), allocated / (double) samples, duration / (samples * 1e3));
    }
}
