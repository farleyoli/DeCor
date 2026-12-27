package fso.decor;

import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * What DeepSeek has cost so far. Its API doesn't report costs, only the tokens of each request, so they are computed
 * here and logged, one line per request: time, cached input tokens, other input tokens, output tokens, dollars.
 */
class DeepSeekUsage {
    // Off-peak dollars per million tokens of deepseek-flash; peak hours cost twice as much.
    // From https://api-docs.deepseek.com/quick_start/pricing
    static final String PRICES_AS_OF = "2026-12-27";
    private static final double CACHED_INPUT = 0.003;
    private static final double INPUT = 0.15;
    private static final double OUTPUT = 0.6;

    static class Summary {
        int requests = 0;
        double last = 0;
        double thisMonth = 0;
        double total = 0;
    }

    private static class Entry {
        final Instant time;
        final double cost;

        Entry(Instant time, double cost) {
            this.time = time;
            this.cost = cost;
        }
    }

    private static List<Entry> entries;  // null until read from the log

    /** Logs a successful reply sent at the given time. Never fails: the card matters more than its cost. */
    static synchronized void record(String reply, Instant time) {
        try {
            JSONObject usage = new JSONObject(reply).optJSONObject("usage");
            if (usage == null)
                return;
            long input = usage.optLong("prompt_tokens");
            JSONObject details = usage.optJSONObject("prompt_tokens_details");
            long cached = usage.optLong("prompt_cache_hit_tokens",
                    details == null ? 0 : details.optLong("cached_tokens"));
            long output = usage.optLong("completion_tokens");
            double cost = cost(cached, input - cached, output, time);

            load();
            entries.add(new Entry(time, cost));
            Files.writeString(getFile(), String.format(Locale.ROOT, "%s,%d,%d,%d,%.8f%n", time, cached, input - cached,
                    output, cost), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception e) {
            System.err.println("Could not record the cost of a DeepSeek request: " + e);
        }
    }

    static double cost(long cachedInput, long otherInput, long output, Instant time) {
        double dollars = (cachedInput * CACHED_INPUT + otherInput * INPUT + output * OUTPUT) / 1e6;
        return isPeak(time) ? 2 * dollars : dollars;
    }

    /** Chinese public holidays, which are off-peak, are not known here. */
    static boolean isPeak(Instant time) {
        ZonedDateTime utc = time.atZone(ZoneOffset.UTC);
        if (utc.getDayOfWeek() == DayOfWeek.SATURDAY || utc.getDayOfWeek() == DayOfWeek.SUNDAY)
            return false;
        int hour = utc.getHour();
        return hour >= 1 && hour < 4 || hour >= 6 && hour < 10;
    }

    static synchronized Summary summarize(YearMonth month) {
        load();
        Summary summary = new Summary();
        for (Entry entry : entries) {
            summary.requests++;
            summary.last = entry.cost;
            summary.total += entry.cost;
            if (YearMonth.from(entry.time.atZone(ZoneId.systemDefault())).equals(month))
                summary.thisMonth += entry.cost;
        }
        return summary;
    }

    /** Forgets what was read, so that the log is read again. */
    static synchronized void reload() {
        entries = null;
    }

    private static void load() {
        if (entries != null)
            return;
        entries = new ArrayList<>();
        if (!Files.exists(getFile()))
            return;
        try {
            for (String line : Files.readAllLines(getFile(), StandardCharsets.UTF_8)) {
                String[] fields = line.split(",");
                try {
                    entries.add(new Entry(Instant.parse(fields[0]), Double.parseDouble(fields[4])));
                } catch (RuntimeException e) {
                    System.err.println("Ignoring a damaged line in " + getFile() + ": " + line);
                }
            }
        } catch (IOException e) {
            System.err.println("Could not read " + getFile() + ": " + e.getMessage());
        }
    }

    static Path getFile() {
        return new File(GlobalConfig.getBaseFolder(),
                GlobalConfig.isTestMode() ? "deepseek-usage-test.csv" : "deepseek-usage.csv").toPath();
    }
}
