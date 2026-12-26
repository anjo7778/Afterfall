import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.TreeMap;
import java.util.regex.Pattern;
import jdk.jfr.consumer.RecordingFile;

/** Match the first and worst observed client intervals to JFR without exporting JVM commands. */
public final class ArrivalSamples {
    private static final DateTimeFormatter TIME =
            DateTimeFormatter.ofPattern("ddMMMyyyy HH:mm:ss.SSS", Locale.ENGLISH);
    private static final Pattern TRACE = Pattern.compile(
            "ARRIVAL trace=(\\d+) startUs=(\\d+) gapUs=(\\d+) .*? loads=(\\d+)");

    private static String category(String stack) {
        if (stack.contains("handleLevelChunkWithLight") || stack.contains("replaceWithPacketData")) return "chunk packet";
        if (stack.contains("handleUpdateRecipes")) return "recipe packet";
        if (stack.contains("runLightUpdates")) return "light updates";
        if (stack.contains("loadClass")) return "class loading";
        if (stack.contains("renderLevel")) return "level render";
        if (stack.contains("runAllTasks")) return "other tasks";
        return "other";
    }

    private static final class Interval {
        final int index, loads;
        final Instant start, stop;
        final long gap;
        final TreeMap<String, Integer> samples = new TreeMap<>();
        double paused;

        Interval(Instant base, java.util.regex.MatchResult row) {
            index = Integer.parseInt(row.group(1));
            start = base.plusNanos(Long.parseLong(row.group(2)) * 1000);
            gap = Long.parseLong(row.group(3));
            stop = start.plusNanos(gap * 1000);
            loads = Integer.parseInt(row.group(4));
        }

        void record(jdk.jfr.consumer.RecordedEvent event, String type) {
            if (!event.getStartTime().isBefore(stop) || event.getEndTime().isBefore(start)) return;
            if (type.equals("jdk.GCPhasePause")) {
                var a = event.getStartTime().isBefore(start) ? start : event.getStartTime();
                var b = event.getEndTime().isAfter(stop) ? stop : event.getEndTime();
                paused += Duration.between(a, b).toNanos() / 1e6;
                return;
            }
            var thread = event.getThread("sampledThread");
            if (thread == null || event.getStackTrace() == null || !("main".equals(thread.getJavaName())
                    || "Render thread".equals(thread.getJavaName()))) return;
            var stack = new StringBuilder();
            for (var frame : event.getStackTrace().getFrames()) {
                stack.append(frame.getMethod().getName()).append(' ');
            }
            samples.merge(category(stack.toString()), 1, Integer::sum);
        }
    }

    private static boolean matches(jdk.jfr.consumer.RecordedEvent event) {
        var flags = Arrays.asList(event.getString("jvmArguments").split("\\s+"));
        return flags.contains("-XX:ActiveProcessorCount=2") && flags.contains("-Xmx3G")
                && flags.contains("-XX:+UseG1GC");
    }

    private static void checkServer(Path root) throws Exception {
        try (var recording = new RecordingFile(root.resolve("perf.jfr"))) {
            while (recording.hasMoreEvents()) {
                var event = recording.readEvent();
                if (event.getEventType().getName().equals("jdk.JVMInformation") && matches(event)) {
                    System.out.println(root + " server JVM flags verified");
                    return;
                }
            }
        }
        throw new IllegalStateException("Server JFR lacks matching CPU, heap or collector flags");
    }

    public static void main(String[] args) throws Exception {
        for (String directory : args) {
            var root = Path.of(directory);
            if (!root.getFileName().toString().endsWith("Client")) {
                checkServer(root);
                continue;
            }
            String log = Files.readString(root.resolve("logs/latest.log"));
            int marker = log.indexOf("ARRIVAL start");
            if (marker < 0) throw new IllegalArgumentException("Missing arrival start");
            int pos = log.lastIndexOf('\n', marker) + 2;
            var base = LocalDateTime.parse(log.substring(pos, log.indexOf(']', pos)), TIME)
                    .atZone(ZoneId.systemDefault()).toInstant();
            var frames = TRACE.matcher(log).results().map(row -> new Interval(base, row)).toList();
            if (frames.size() != 60) throw new IllegalArgumentException("Missing arrival trace");
            var selected = new java.util.LinkedHashSet<Interval>();
            selected.add(frames.getFirst());
            selected.add(frames.stream().max(Comparator.comparingInt(i -> i.loads)).orElseThrow());
            selected.add(frames.stream().max(Comparator.comparingLong(i -> i.gap)).orElseThrow());
            boolean limits = false;
            try (var recording = new RecordingFile(root.resolve("perf.jfr"))) {
                while (recording.hasMoreEvents()) {
                    var event = recording.readEvent();
                    String type = event.getEventType().getName();
                    if (type.equals("jdk.JVMInformation")) {
                        limits = matches(event);
                    }
                    if (type.equals("jdk.ExecutionSample") || type.equals("jdk.GCPhasePause")) {
                        for (var interval : selected) interval.record(event, type);
                    }
                }
            }
            if (!limits) throw new IllegalStateException("JFR lacks matching CPU, heap or collector flags");
            for (var i : selected) {
                System.out.printf(Locale.ROOT, "%s frame %d, %d loads, %d us, GC overlap %.2f ms, samples %s%n",
                        directory, i.index, i.loads, i.gap, i.paused, i.samples);
            }
        }
    }
}
