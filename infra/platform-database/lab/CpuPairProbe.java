import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;

/** Networkless CPU scheduling fixture, not a chat, model or Actions benchmark. */
public final class CpuPairProbe {
    public static void main(String[] args) throws Exception {
        var clock = ManagementFactory.getThreadMXBean();
        if (!clock.isCurrentThreadCpuTimeSupported() || !clock.isThreadCpuTimeEnabled()) {
            throw new IllegalStateException("Thread CPU clock required");
        }
        String role = args[0];
        long expires = System.nanoTime() + 90_000_000_000L;
        long state = 1;
        System.out.println("ready");
        for (int round = 0; round < 3; round++) {
            Path trigger = Path.of("/probe", role + round);
            while (!Files.exists(trigger)) {
                if (System.nanoTime() >= expires) return;
                Thread.sleep(25);
            }
            String[] instructions = Files.readString(trigger).split(" ");
            long start = Long.parseLong(instructions[0]);
            long wait = start - System.currentTimeMillis();
            if (wait < 0 || wait > 2000) throw new IllegalStateException("Unmatched start");
            Thread.sleep(wait);
            if (!Boolean.parseBoolean(instructions[1])) {
                System.out.println(round + " idle");
                continue;
            }
            long until = System.nanoTime() + 4_000_000_000L;
            long[] nanos = new long[600];
            int count = 0;
            // One unit is 10 ms of thread CPU, so elapsed time includes quota stalls.
            while (System.nanoTime() < until) {
                long before = System.nanoTime();
                long target = clock.getCurrentThreadCpuTime() + 10_000_000L;
                do {
                    for (int i = 0; i < 8192; i++) state = state * 1664525 + 1013904223;
                } while (clock.getCurrentThreadCpuTime() < target);
                nanos[count++] = System.nanoTime() - before;
            }
            Arrays.sort(nanos, 0, count);
            System.out.printf(Locale.ROOT, "%d %d %.3f %.3f %d%n", round, count,
                nanos[(int)Math.ceil(count * 0.95) - 1] / 1e6, nanos[count - 1] / 1e6, state);
        }
        // Remain observable until the controller reads the last cgroup counters.
        Thread.sleep(15000);
    }
}
