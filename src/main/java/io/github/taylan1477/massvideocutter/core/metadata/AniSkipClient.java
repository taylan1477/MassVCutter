package io.github.taylan1477.massvideocutter.core.metadata;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.github.taylan1477.massvideocutter.core.VolumeAnalyzer;
import io.github.taylan1477.massvideocutter.util.VideoFormats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * Client for fetching community OP/ED timestamps from the AniSkip v2 public REST API,
 * resolving anime series names to MyAnimeList IDs via {@link AnimeMetadataClient}.
 */
public class AniSkipClient {

    private static final Logger logger = LoggerFactory.getLogger(AniSkipClient.class);

    public static final String DEFAULT_BASE_URL = "https://api.aniskip.com/v2";
    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(10);
    private static final Duration REQUEST_TIMEOUT = Duration.ofSeconds(15);

    private static final Pattern NUMERIC_ID_PATTERN = Pattern.compile("^\\d+$");
    private static final Pattern BRACKET_TAGS_PATTERN = Pattern.compile("\\[[^\\]]*\\]|\\([^)]*\\)");
    private static final Pattern EPISODE_MARKER_TAIL_PATTERN = Pattern.compile(
            "(?i)(?:\\s*[\\-\\u2013\\u2014._]\\s*|\\s+)(?:S\\d{1,3}[\\s._-]*E\\d+.*|\\b(?:Ep|Episode)\\.?\\s*\\d+.*|\\d+\\.?\\s*(?:B\\u00f6l\\u00fcm|Bolum)\\b.*)");
    private static final Pattern TRAILING_DASH_NUMBER_PATTERN = Pattern.compile(
            "(?i)\\s*[\\-\\u2013\\u2014]\\s*\\d{1,4}(?:\\b.*)?$");

    public record SkipInterval(
            String skipType,
            double startTime,
            double endTime,
            double episodeLength,
            String skipId
    ) {}

    private final String baseUrl;
    private final AnimeMetadataClient metadataClient;
    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;
    private final ConcurrentHashMap<String, Optional<Long>> malIdCache = new ConcurrentHashMap<>();

    public AniSkipClient() {
        this(DEFAULT_BASE_URL, new AnimeMetadataClient());
    }

    public AniSkipClient(String baseUrl, AnimeMetadataClient metadataClient) {
        this.baseUrl = normalizeBaseUrl(baseUrl);
        this.metadataClient = Objects.requireNonNull(metadataClient, "metadataClient must not be null");
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(CONNECT_TIMEOUT)
                .build();
        this.objectMapper = new ObjectMapper();
    }

    public static URI buildSkipTimesUri(String baseUrl, long malId, int episodeNumber, double episodeLength) {
        String normalized = normalizeBaseUrl(baseUrl);
        String lenStr = (Double.isFinite(episodeLength) && episodeLength > 0.0)
                ? String.format(Locale.US, "%.3f", episodeLength)
                : "0";
        return URI.create(normalized + "/skip-times/" + malId + "/" + episodeNumber
                + "?types=op&types=mixed-op&types=ed&types=mixed-ed&episodeLength=" + lenStr);
    }

    public List<SkipInterval> fetchSkipTimes(long malId, int episodeNumber, double episodeLength) {
        if (malId <= 0L || episodeNumber <= 0) {
            return List.of();
        }

        List<SkipInterval> primary = fetchSkipTimesSingle(malId, episodeNumber, episodeLength);
        boolean needOp = !hasCategory(primary, "op", "mixed-op");
        boolean needEd = !hasCategory(primary, "ed", "mixed-ed");
        if (episodeLength > 0.0 && (needOp || needEd)) {
            List<SkipInterval> relaxed = fetchSkipTimesSingle(malId, episodeNumber, 0.0);
            if (!relaxed.isEmpty()) {
                List<SkipInterval> merged = new ArrayList<>(primary);
                for (SkipInterval item : relaxed) {
                    boolean isOp = "op".equals(item.skipType()) || "mixed-op".equals(item.skipType());
                    boolean isEd = "ed".equals(item.skipType()) || "mixed-ed".equals(item.skipType());
                    if ((needOp && isOp) || (needEd && isEd)) {
                        merged.add(item);
                    }
                }
                return List.copyOf(merged);
            }
        }
        return primary;
    }

    private List<SkipInterval> fetchSkipTimesSingle(long malId, int episodeNumber, double episodeLength) {
        URI uri = buildSkipTimesUri(baseUrl, malId, episodeNumber, episodeLength);
        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(uri)
                    .timeout(REQUEST_TIMEOUT)
                    .header("Accept", "application/json")
                    .GET()
                    .build();

            HttpResponse<String> response =
                    httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() == 404) {
                logger.debug("AniSkip has no skip-times for malId={} ep={} len={}", malId, episodeNumber, episodeLength);
                return List.of();
            }
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                logger.warn("AniSkip returned HTTP {} for malId={} ep={}", response.statusCode(), malId, episodeNumber);
                return List.of();
            }

            return parseSkipTimesResponse(response.body());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            logger.warn("AniSkip request interrupted for malId={} ep={}", malId, episodeNumber);
            return List.of();
        } catch (IOException | IllegalArgumentException e) {
            logger.warn("AniSkip request failed for malId={} ep={}: {}", malId, episodeNumber, e.getMessage());
            return List.of();
        }
    }

    private static boolean hasCategory(List<SkipInterval> intervals, String primary, String secondary) {
        for (SkipInterval interval : intervals) {
            if (primary.equals(interval.skipType()) || secondary.equals(interval.skipType())) {
                return true;
            }
        }
        return false;
    }

    public static List<SkipInterval> parseSkipTimesResponse(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }

        try {
            ObjectMapper mapper = new ObjectMapper();
            JsonNode root = mapper.readTree(json);
            if (root == null || !root.path("found").asBoolean(false)) {
                return List.of();
            }
            JsonNode resultsNode = root.path("results");
            if (!resultsNode.isArray()) {
                return List.of();
            }

            List<SkipInterval> intervals = new ArrayList<>();
            for (JsonNode item : resultsNode) {
                String skipType = item.path("skipType").asText("").trim().toLowerCase(Locale.ROOT);
                String skipId = item.path("skipId").asText("").trim();
                double epLength = item.path("episodeLength").asDouble(0.0);
                JsonNode intervalNode = item.path("interval");
                if (!intervalNode.isObject()
                        || !intervalNode.has("startTime")
                        || !intervalNode.has("endTime")) {
                    continue;
                }
                double start = intervalNode.path("startTime").asDouble(-1.0);
                double end = intervalNode.path("endTime").asDouble(-1.0);
                if (!Double.isFinite(start) || !Double.isFinite(end) || start < 0.0 || end <= start) {
                    continue;
                }
                double safeEpLength = (Double.isFinite(epLength) && epLength > 0.0) ? epLength : 0.0;
                intervals.add(new SkipInterval(skipType, start, end, safeEpLength, skipId));
            }
            return List.copyOf(intervals);
        } catch (IOException e) {
            logger.debug("Failed to parse AniSkip JSON response: {}", e.getMessage());
            return List.of();
        }
    }

    public static Optional<VolumeAnalyzer.IntroOutroResult> toIntroOutroResult(
            List<SkipInterval> intervals,
            double fallbackDuration) {
        if (intervals == null || intervals.isEmpty()) {
            return Optional.empty();
        }

        double totalDuration = (Double.isFinite(fallbackDuration) && fallbackDuration > 0.0) ? fallbackDuration : 0.0;
        if (totalDuration <= 0.0) {
            for (SkipInterval s : intervals) {
                if (s.episodeLength() > totalDuration) {
                    totalDuration = s.episodeLength();
                }
            }
        }
        if (totalDuration <= 0.0) {
            for (SkipInterval s : intervals) {
                if (s.endTime() > totalDuration) {
                    totalDuration = s.endTime();
                }
            }
        }
        if (totalDuration <= 0.0) {
            return Optional.empty();
        }

        double maxOpStart = totalDuration * 0.50;
        double minEdStart = totalDuration * 0.50;

        SkipInterval op = pickBestIntervalInHalf(intervals, "op", "mixed-op", 0.0, maxOpStart);
        SkipInterval ed = pickBestIntervalInHalf(intervals, "ed", "mixed-ed", minEdStart, totalDuration);
        if (op == null && ed == null) {
            return Optional.empty();
        }

        double introStart = op != null ? op.startTime() : 0.0;
        double introEnd = op != null ? Math.min(op.endTime(), totalDuration) : 0.0;
        double outroStart = ed != null ? Math.min(ed.startTime(), totalDuration) : 0.0;
        double outroEnd = ed != null ? Math.min(ed.endTime(), totalDuration) : 0.0;

        double trimStart = op != null ? introEnd : 0.0;
        double trimEnd = ed != null ? outroStart : totalDuration;
        if (trimEnd <= trimStart) {
            return Optional.empty();
        }

        return Optional.of(new VolumeAnalyzer.IntroOutroResult(
                introStart, introEnd, outroStart, outroEnd, trimStart, trimEnd, totalDuration
        ));
    }

    public Optional<Long> resolveMalIdCached(String seriesOrMalId) {
        if (seriesOrMalId == null || seriesOrMalId.isBlank()) {
            return Optional.empty();
        }
        String trimmed = seriesOrMalId.trim();
        if (NUMERIC_ID_PATTERN.matcher(trimmed).matches()) {
            try {
                long id = Long.parseLong(trimmed);
                return id > 0L ? Optional.of(id) : Optional.empty();
            } catch (NumberFormatException e) {
                return Optional.empty();
            }
        }
        String cacheKey = trimmed.toLowerCase(Locale.ROOT);
        return malIdCache.computeIfAbsent(cacheKey, k -> metadataClient.resolveMalId(trimmed));
    }

    public Optional<VolumeAnalyzer.IntroOutroResult> detectEpisode(
            String seriesOrMalId,
            int episodeNumber,
            double videoDuration) {
        if (episodeNumber <= 0) {
            return Optional.empty();
        }
        Optional<Long> malId = resolveMalIdCached(seriesOrMalId);
        if (malId.isEmpty()) {
            return Optional.empty();
        }
        List<SkipInterval> intervals = fetchSkipTimes(malId.get(), episodeNumber, videoDuration);
        return toIntroOutroResult(intervals, videoDuration);
    }

    public static String inferSeriesNameFromFilename(String filename) {
        if (filename == null || filename.isBlank()) {
            return "";
        }
        String clean = VideoFormats.stripVideoExtension(filename);
        clean = BRACKET_TAGS_PATTERN.matcher(clean).replaceAll(" ");
        clean = clean.replace('_', ' ').replaceAll("\\s+", " ").trim();
        clean = EPISODE_MARKER_TAIL_PATTERN.matcher(clean).replaceFirst("");
        clean = TRAILING_DASH_NUMBER_PATTERN.matcher(clean).replaceFirst("");
        clean = clean.replaceAll("[\\s\\-_\\.]+$", "").replaceAll("\\s+", " ").trim();
        return clean;
    }

    private static SkipInterval pickBestIntervalInHalf(
            List<SkipInterval> intervals,
            String primaryType,
            String secondaryType,
            double minStart,
            double maxStart) {
        for (SkipInterval interval : intervals) {
            if (primaryType.equals(interval.skipType())
                    && interval.startTime() >= minStart
                    && interval.startTime() <= maxStart) {
                return interval;
            }
        }
        for (SkipInterval interval : intervals) {
            if (secondaryType.equals(interval.skipType())
                    && interval.startTime() >= minStart
                    && interval.startTime() <= maxStart) {
                return interval;
            }
        }
        return null;
    }

    private static String normalizeBaseUrl(String url) {
        String result = (url == null || url.isBlank()) ? DEFAULT_BASE_URL : url.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }
}
