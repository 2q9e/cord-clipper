package dev.q2e.cordclipper.capture;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses region labels from the plain text already rendered in the sidebar. */
public final class ScoreboardRegionParser {
    private static final Pattern LABELED_REGION = Pattern.compile(
            "(?i)(?:^[^\\p{L}\\p{N}]*|[|\\x{2022}]\\s*)"
                    + "(?:server\\s+)?(region|location|geo|datacenter|data[\\s_-]*center|cluster)\\b"
                    + "\\s*(?:code\\b)?\\s*[:=\\-\\x{2013}\\x{2014}|\\x{2022}]?"
                    + "\\s*([^|\\x{2022}]+?)\\s*(?=[|\\x{2022}]|$)"
    );
    private static final Pattern PING_CONTEXT = Pattern.compile(
            "(?i)\\b(?:ping|latency|rtt)\\b|\\b\\d+(?:[.,]\\d+)?\\s*(?:ms|msec|milliseconds?)\\b"
    );
    private static final Pattern NO_REGION_VALUE = Pattern.compile(
            "(?i)^(?:n\\s*/\\s*a|not\\s+available|unavailable|none|unknown|--+)$"
    );
    private static final Set<String> MISSING_REGION_VALUES = Set.of("n a", "not available", "unavailable", "none", "unknown");
    private static final Pattern PARENTHETICAL = Pattern.compile(
            "[\\(\\[\\{<]\\s*([^\\)\\]\\}>]{1,48}?)\\s*[\\)\\]\\}>]"
    );
    private static final Pattern PING_FIELD_SEPARATOR = Pattern.compile("[|\\x{2022}\\x{00B7};,:=]");
    private static final Pattern REGION_BEFORE_PING = Pattern.compile(
            "(?i)^\\s*(.{1,64}?)\\s*[|\\x{2022}\\x{2013}\\x{2014}-]+\\s*(?:ping|latency|rtt)\\b"
    );
    private static final Pattern REGION_BEFORE_LATENCY_VALUE = Pattern.compile(
            "(?i)^\\s*(.{1,64}?)\\s*[|\\x{2022}\\x{2013}\\x{2014}-]+\\s*"
                    + "\\d+(?:[.,]\\d+)?\\s*(?:(?:ms|msec|milliseconds?)\\b)?"
    );
    private static final Pattern REGION_AFTER_LATENCY = Pattern.compile(
            "(?i)\\b\\d+(?:[.,]\\d+)?\\s*(?:(?:ms|msec|milliseconds?)\\b)?\\s*(.*)$"
    );
    private static final Pattern REGION_BEFORE_LATENCY = Pattern.compile(
            "(?i)\\b(?:ping|latency|rtt)\\b\\s*[:=\\-]?\\s*(.*?)\\s*"
                    + "\\b\\d+(?:[.,]\\d+)?\\s*(?:(?:ms|msec|milliseconds?)\\b)?"
    );
    private static final Pattern LATENCY = Pattern.compile(
            "(?i)\\b\\d+(?:[.,]\\d+)?\\s*(?:ms|msec|milliseconds?)\\b"
    );
    private static final Pattern NON_ALPHANUMERIC = Pattern.compile("[^\\p{L}\\p{N}]+");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");
    private static final Pattern NUMERIC_TOKEN = Pattern.compile("\\b\\d+(?:[.,]\\d+)?\\b");
    private static final Pattern REGION_WORDS = Pattern.compile("[\\p{L}]+(?: [\\p{L}]+){0,5}");
    private static final Pattern NON_REGION_TERMS = Pattern.compile(
            "(?i)\\b(?:tps|cps|fps|mspt|kdr|kills?|deaths?|crystals?|online|players?|shop|survival|skyblock|team|rank|coins?|money|ping|latency|rtt|welcome|lobb(?:y|ies)|hub|network|"
                    + "bedwars|skywars|duels?|practice|gamemodes?|games?|modes?|queue|waiting|loading|connecting|connected|click|join|visit|start|menu|store|website|discord|vote|score|map|ip|address|status|quality|connection)\\b"
    );
    private static final Set<String> PING_QUALITY_LABELS = Set.of(
            "good", "great", "excellent", "fair", "poor", "bad", "stable", "unstable", "fast", "slow",
            "very good", "very fast", "very slow", "very poor", "very bad", "okay", "ok", "average",
            "normal", "mediocre", "perfect", "optimal", "terrible", "unplayable"
    );
    private static final Pattern IGNORED_LABELS = Pattern.compile(
            "(?i)\\b(?:ping|latency|region|location|server)\\b"
    );
    private static final Pattern CODE = Pattern.compile("[\\p{L}][\\p{L}\\p{N}]{1,11}");
    private static final Pattern NUMBERED_REGION_IDENTIFIER = Pattern.compile(
            "(?i)[\\p{L}][\\p{L}\\p{N}]*(?:[-_][\\p{L}\\p{N}]+)+"
    );
    private static final Pattern REGION_ALIAS_CODE = Pattern.compile("[a-z0-9]{2,12}");
    private static final Set<String> BASE_REGION_CODES = Set.of("na", "eu", "as", "sa", "af", "me", "oc");

    private static final Map<String, String> REGION_NAMES = Map.ofEntries(
            Map.entry("na", "North America (NA)"),
            Map.entry("nam", "North America (NAM)"),
            Map.entry("north america", "North America (NA)"),
            Map.entry("nae", "North America East (NAE)"),
            Map.entry("na east", "North America East (NAE)"),
            Map.entry("na e", "North America East (NAE)"),
            Map.entry("use", "North America East (NAE)"),
            Map.entry("us east", "North America East (NAE)"),
            Map.entry("us e", "North America East (NAE)"),
            Map.entry("us eastern", "North America East (NAE)"),
            Map.entry("usa east", "North America East (NAE)"),
            Map.entry("north america eastern", "North America East (NAE)"),
            Map.entry("north america east", "North America East (NAE)"),
            Map.entry("north american east", "North America East (NAE)"),
            Map.entry("naw", "North America West (NAW)"),
            Map.entry("na west", "North America West (NAW)"),
            Map.entry("na w", "North America West (NAW)"),
            Map.entry("usw", "North America West (NAW)"),
            Map.entry("us west", "North America West (NAW)"),
            Map.entry("us w", "North America West (NAW)"),
            Map.entry("us western", "North America West (NAW)"),
            Map.entry("usa west", "North America West (NAW)"),
            Map.entry("north america western", "North America West (NAW)"),
            Map.entry("north america west", "North America West (NAW)"),
            Map.entry("north american west", "North America West (NAW)"),
            Map.entry("nac", "North America Central (NAC)"),
            Map.entry("na central", "North America Central (NAC)"),
            Map.entry("na c", "North America Central (NAC)"),
            Map.entry("usc", "North America Central (NAC)"),
            Map.entry("us central", "North America Central (NAC)"),
            Map.entry("us c", "North America Central (NAC)"),
            Map.entry("north america central", "North America Central (NAC)"),
            Map.entry("nas", "North America South (NAS)"),
            Map.entry("na south", "North America South (NAS)"),
            Map.entry("north america south", "North America South (NAS)"),
            Map.entry("can", "Canada (CAN)"),
            Map.entry("canada", "Canada (CAN)"),
            Map.entry("ca central", "Canada Central (CA Central)"),
            Map.entry("canada central", "Canada Central (CA Central)"),
            Map.entry("ca east", "Canada East (CA East)"),
            Map.entry("canada east", "Canada East (CA East)"),
            Map.entry("ca west", "Canada West (CA West)"),
            Map.entry("canada west", "Canada West (CA West)"),
            Map.entry("cam", "Central America (CAM)"),
            Map.entry("central america", "Central America (CAM)"),
            Map.entry("car", "Caribbean (CAR)"),
            Map.entry("caribbean", "Caribbean (CAR)"),
            Map.entry("eu", "Europe (EU)"),
            Map.entry("europe", "Europe (EU)"),
            Map.entry("eue", "Europe East (EUE)"),
            Map.entry("eu east", "Europe East (EUE)"),
            Map.entry("eu e", "Europe East (EUE)"),
            Map.entry("europe east", "Europe East (EUE)"),
            Map.entry("europe eastern", "Europe East (EUE)"),
            Map.entry("euw", "Europe West (EUW)"),
            Map.entry("eu west", "Europe West (EUW)"),
            Map.entry("eu w", "Europe West (EUW)"),
            Map.entry("europe west", "Europe West (EUW)"),
            Map.entry("europe western", "Europe West (EUW)"),
            Map.entry("eun", "Europe North (EUN)"),
            Map.entry("eu north", "Europe North (EUN)"),
            Map.entry("eu n", "Europe North (EUN)"),
            Map.entry("europe north", "Europe North (EUN)"),
            Map.entry("eus", "Europe South (EUS)"),
            Map.entry("eu south", "Europe South (EUS)"),
            Map.entry("eu s", "Europe South (EUS)"),
            Map.entry("europe south", "Europe South (EUS)"),
            Map.entry("euc", "Europe Central (EUC)"),
            Map.entry("eu central", "Europe Central (EUC)"),
            Map.entry("eu c", "Europe Central (EUC)"),
            Map.entry("europe central", "Europe Central (EUC)"),
            Map.entry("emea", "Europe, Middle East & Africa (EMEA)"),
            Map.entry("europe middle east africa", "Europe, Middle East & Africa (EMEA)"),
            Map.entry("as", "Asia (AS)"),
            Map.entry("asia", "Asia (AS)"),
            Map.entry("ase", "Asia East (ASE)"),
            Map.entry("asia east", "Asia East (ASE)"),
            Map.entry("east asia", "Asia East (ASE)"),
            Map.entry("asia northeast", "Asia Northeast (Asia NE)"),
            Map.entry("asw", "Asia West (ASW)"),
            Map.entry("asia west", "Asia West (ASW)"),
            Map.entry("asia south", "Asia South (Asia S)"),
            Map.entry("south asia", "Asia South (Asia S)"),
            Map.entry("sea", "Southeast Asia (SEA)"),
            Map.entry("southeast asia", "Southeast Asia (SEA)"),
            Map.entry("south east asia", "Southeast Asia (SEA)"),
            Map.entry("apac", "Asia Pacific (APAC)"),
            Map.entry("asia pacific", "Asia Pacific (APAC)"),
            Map.entry("ap southeast", "Southeast Asia (APAC)"),
            Map.entry("ap south", "South Asia (APAC)"),
            Map.entry("ap northeast", "Northeast Asia (APAC)"),
            Map.entry("oce", "Oceania (OCE)"),
            Map.entry("oc", "Oceania (OCE)"),
            Map.entry("oceania", "Oceania (OCE)"),
            Map.entry("au", "Oceania (OCE)"),
            Map.entry("aus", "Oceania (OCE)"),
            Map.entry("anz", "Australia and New Zealand (ANZ)"),
            Map.entry("new zealand", "New Zealand (NZ)"),
            Map.entry("nz", "New Zealand (NZ)"),
            Map.entry("sa", "South America (SA)"),
            Map.entry("sam", "South America (SA)"),
            Map.entry("south america", "South America (SA)"),
            Map.entry("sae", "South America East (SAE)"),
            Map.entry("sa east", "South America East (SAE)"),
            Map.entry("south america east", "South America East (SAE)"),
            Map.entry("saw", "South America West (SAW)"),
            Map.entry("sa west", "South America West (SAW)"),
            Map.entry("south america west", "South America West (SAW)"),
            Map.entry("latam", "Latin America (LATAM)"),
            Map.entry("latin america", "Latin America (LATAM)"),
            Map.entry("br", "Brazil (BR)"),
            Map.entry("bra", "Brazil (BR)"),
            Map.entry("brazil", "Brazil (BR)"),
            Map.entry("af", "Africa (AF)"),
            Map.entry("afr", "Africa (AF)"),
            Map.entry("africa", "Africa (AF)"),
            Map.entry("afe", "Africa East (AFE)"),
            Map.entry("af east", "Africa East (AFE)"),
            Map.entry("africa east", "Africa East (AFE)"),
            Map.entry("afw", "Africa West (AFW)"),
            Map.entry("af west", "Africa West (AFW)"),
            Map.entry("africa west", "Africa West (AFW)"),
            Map.entry("afs", "Africa South (AFS)"),
            Map.entry("af south", "Africa South (AFS)"),
            Map.entry("africa south", "Africa South (AFS)"),
            Map.entry("south africa", "South Africa (ZA)"),
            Map.entry("za", "South Africa (ZA)"),
            Map.entry("me south", "Middle East South (ME South)"),
            Map.entry("me north", "Middle East North (ME North)"),
            Map.entry("me", "Middle East (ME)"),
            Map.entry("mena", "Middle East (ME)"),
            Map.entry("middle east", "Middle East (ME)"),
            Map.entry("middle eastern", "Middle East (ME)"),
            Map.entry("gulf", "Middle East (Gulf)")
    );
    private static final Pattern KNOWN_REGION_TOKEN = Pattern.compile(
            "(?i)\\b(" + REGION_NAMES.keySet().stream()
                    .filter(key -> REGION_ALIAS_CODE.matcher(key).matches())
                    .sorted((left, right) -> Integer.compare(right.length(), left.length()))
                    .map(Pattern::quote)
                    .collect(java.util.stream.Collectors.joining("|")) + ")\\b"
    );
    private static final Pattern REGION_CODE_TOKEN = Pattern.compile(
            "(?i)\\b(" + REGION_NAMES.values().stream()
                    .map(ScoreboardRegionParser::codeFromDisplayName)
                    .filter(code -> code != null)
                    .filter(code -> !BASE_REGION_CODES.contains(code.toLowerCase(Locale.ROOT)))
                    .distinct()
                    .sorted((left, right) -> Integer.compare(right.length(), left.length()))
                    .map(Pattern::quote)
                    .collect(java.util.stream.Collectors.joining("|")) + ")\\b"
    );
    private static final Set<String> KNOWN_REGION_NAMES = Set.copyOf(REGION_NAMES.values());
    private static final List<Map.Entry<String, String>> REGION_ALIASES_BY_LENGTH = REGION_NAMES.entrySet().stream()
            .sorted((left, right) -> Integer.compare(right.getKey().length(), left.getKey().length()))
            .toList();

    private static final int REGION_LABEL_PRIORITY = 1_000;
    private static final int OTHER_REGION_LABEL_PRIORITY = 900;
    private static final int LOCATION_LABEL_PRIORITY = 600;
    private static final int PING_FIELD_PRIORITY = 800;
    private static final int PING_TOKEN_PRIORITY = 750;
    private static final int PING_PARENTHETICAL_PRIORITY = 800;
    private static final int STANDALONE_KNOWN_PRIORITY = 750;
    private static final int STANDALONE_UNKNOWN_PRIORITY = 400;
    private static final int KNOWN_REGION_BONUS = 200;

    private record RegionCandidate(String value, int priority, int lineIndex, int position, int order) {
    }

    private ScoreboardRegionParser() {
    }

    public static Optional<String> findRegion(List<String> lines) {
        if (lines == null || lines.isEmpty()) {
            return Optional.empty();
        }

        List<RegionCandidate> candidates = new ArrayList<>();
        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            String line = plainLine(lines.get(lineIndex));
            if (line != null) {
                collectLabeledCandidates(candidates, line, lineIndex);
            }
        }

        for (int lineIndex = 0; lineIndex < lines.size(); lineIndex++) {
            String line = plainLine(lines.get(lineIndex));
            if (line == null) {
                continue;
            }

            boolean pingContext = PING_CONTEXT.matcher(line).find();
            Optional<String> wholeLine = pingContext ? normalizePingRegion(line) : normalizeRegion(line);
            if (wholeLine.isPresent()) {
                String value = wholeLine.get();
                if (KNOWN_REGION_NAMES.contains(value)) {
                    addCandidate(candidates, value, STANDALONE_KNOWN_PRIORITY, lineIndex, 0);
                } else if (!pingContext && isPlausibleStandaloneCandidate(value)) {
                    addCandidate(candidates, value, STANDALONE_UNKNOWN_PRIORITY, lineIndex, 0);
                } else if (pingContext && isPlausibleStandaloneCandidate(value)) {
                    addCandidate(candidates, value, PING_TOKEN_PRIORITY, lineIndex, 0, true);
                }
            }

            if (pingContext) {
                collectPingCandidates(candidates, line, lineIndex);
            }
        }

        return candidates.stream()
                .sorted(Comparator.comparingInt(RegionCandidate::priority).reversed()
                        .thenComparingInt(RegionCandidate::lineIndex)
                        .thenComparingInt(RegionCandidate::position)
                        .thenComparingInt(RegionCandidate::order))
                .map(RegionCandidate::value)
                .findFirst();
    }

    private static void collectLabeledCandidates(List<RegionCandidate> candidates, String line, int lineIndex) {
        boolean pingContext = PING_CONTEXT.matcher(line).find();
        Matcher labeled = LABELED_REGION.matcher(line);
        while (labeled.find()) {
            String label = labeled.group(1).toLowerCase(Locale.ROOT).replaceAll("[\\s_-]+", "");
            int priority = label.equals("region")
                    ? REGION_LABEL_PRIORITY
                    : label.equals("location") ? LOCATION_LABEL_PRIORITY : OTHER_REGION_LABEL_PRIORITY;
            addCandidate(candidates, labeled.group(2), priority, lineIndex, labeled.start(2), pingContext);
        }
    }

    private static void collectPingCandidates(List<RegionCandidate> candidates, String line, int lineIndex) {
        Matcher parenthetical = PARENTHETICAL.matcher(line);
        while (parenthetical.find()) {
            addCandidate(candidates, parenthetical.group(1), PING_PARENTHETICAL_PRIORITY,
                    lineIndex, parenthetical.start(1), true);
        }

        addPatternCandidates(candidates, line, REGION_BEFORE_PING, lineIndex);
        addPatternCandidates(candidates, line, REGION_BEFORE_LATENCY_VALUE, lineIndex);
        addPatternCandidates(candidates, line, REGION_AFTER_LATENCY, lineIndex);
        addPatternCandidates(candidates, line, REGION_BEFORE_LATENCY, lineIndex);

        if (!containsNonRegionTerm(line)) {
            Matcher knownCode = KNOWN_REGION_TOKEN.matcher(line);
            while (knownCode.find()) {
                addCandidate(candidates, knownCode.group(1), PING_TOKEN_PRIORITY,
                        lineIndex, knownCode.start(1), true);
            }
        }
    }

    private static void addPatternCandidates(List<RegionCandidate> candidates, String line,
                                             Pattern pattern, int lineIndex) {
        Matcher matcher = pattern.matcher(line);
        while (matcher.find()) {
            addPingFieldCandidates(candidates, matcher.group(1), lineIndex, matcher.start(1));
        }
    }

    private static void addPingFieldCandidates(List<RegionCandidate> candidates, String value,
                                               int lineIndex, int basePosition) {
        Optional<String> wholeValue = normalizePingRegion(value);
        if (wholeValue.filter(KNOWN_REGION_NAMES::contains).isPresent()) {
            addCandidate(candidates, wholeValue.get(), PING_FIELD_PRIORITY, lineIndex, basePosition);
        }

        Matcher separators = PING_FIELD_SEPARATOR.matcher(value);
        int fieldStart = 0;
        while (separators.find()) {
            addCandidate(candidates, value.substring(fieldStart, separators.start()), PING_FIELD_PRIORITY,
                    lineIndex, basePosition + fieldStart, true);
            fieldStart = separators.end();
        }
        addCandidate(candidates, value.substring(fieldStart), PING_FIELD_PRIORITY,
                lineIndex, basePosition + fieldStart, true);
    }

    private static void addCandidate(List<RegionCandidate> candidates, String rawValue, int basePriority,
                                     int lineIndex, int position) {
        addCandidate(candidates, rawValue, basePriority, lineIndex, position, false);
    }

    private static void addCandidate(List<RegionCandidate> candidates, String rawValue, int basePriority,
                                     int lineIndex, int position, boolean pingContext) {
        Optional<String> normalized = pingContext ? normalizePingRegion(rawValue) : normalizeRegion(rawValue);
        if (normalized.isEmpty()) {
            return;
        }

        String value = normalized.get();
        int priority = basePriority + (KNOWN_REGION_NAMES.contains(value) ? KNOWN_REGION_BONUS : 0);
        candidates.add(new RegionCandidate(value, priority, lineIndex, position, candidates.size()));
    }

    private static boolean isPlausibleStandaloneCandidate(String value) {
        return CODE.matcher(value).matches() || NUMBERED_REGION_IDENTIFIER.matcher(value).matches()
                || REGION_WORDS.matcher(value.toLowerCase(Locale.ROOT)).matches();
    }

    private static String plainLine(String line) {
        return line == null ? null : line.replace('\u00A0', ' ');
    }

    private static Optional<String> normalizePingRegion(String rawValue) {
        return isPingQualityLabel(rawValue) ? Optional.empty() : normalizeRegion(rawValue);
    }

    private static boolean isPingQualityLabel(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return false;
        }

        String normalized = LATENCY.matcher(rawValue.toLowerCase(Locale.ROOT)).replaceAll(" ");
        normalized = NUMERIC_TOKEN.matcher(normalized).replaceAll(" ");
        normalized = IGNORED_LABELS.matcher(normalized).replaceAll(" ");
        normalized = NON_ALPHANUMERIC.matcher(normalized)
                .replaceAll(" ")
                .trim();
        normalized = WHITESPACE.matcher(normalized).replaceAll(" ");
        return PING_QUALITY_LABELS.contains(normalized);
    }

    private static boolean containsNonRegionTerm(String rawValue) {
        String candidate = LATENCY.matcher(rawValue).replaceAll(" ");
        candidate = IGNORED_LABELS.matcher(candidate).replaceAll(" ");
        candidate = NON_ALPHANUMERIC.matcher(candidate).replaceAll(" ");
        candidate = WHITESPACE.matcher(candidate).replaceAll(" ").trim();
        return NON_REGION_TERMS.matcher(candidate).find();
    }

    private static Optional<String> normalizeRegion(String rawValue) {
        if (rawValue == null || rawValue.isBlank()) {
            return Optional.empty();
        }

        String candidate = rawValue.replace('\u00A0', ' ').trim();
        String originalCandidate = candidate;
        if (NO_REGION_VALUE.matcher(candidate).matches()) {
            return Optional.empty();
        }
        candidate = LATENCY.matcher(candidate).replaceAll(" ");
        candidate = IGNORED_LABELS.matcher(candidate).replaceAll(" ");
        candidate = NON_ALPHANUMERIC.matcher(candidate).replaceAll(" ").trim();
        candidate = WHITESPACE.matcher(candidate).replaceAll(" ");
        if (candidate.isEmpty()) {
            return Optional.empty();
        }

        String key = candidate.toLowerCase(Locale.ROOT);
        if (MISSING_REGION_VALUES.contains(key)) {
            return Optional.empty();
        }
        String display = REGION_NAMES.get(key);
        if (display != null) {
            return Optional.of(display);
        }

        if (containsNonRegionTerm(key)) {
            return Optional.empty();
        }

        // Prefer a specific code if a scoreboard displays both its broad region and code.
        Matcher regionCode = REGION_CODE_TOKEN.matcher(key);
        if (regionCode.find()) {
            display = REGION_NAMES.get(regionCode.group(1).toLowerCase(Locale.ROOT));
            if (display != null) {
                return Optional.of(display);
            }
        }

        // Keep numbered region identifiers such as NA1 or EU2 intact.
        if (CODE.matcher(key).matches()) {
            return NON_REGION_TERMS.matcher(key).find()
                    ? Optional.empty()
                    : Optional.of(key.toUpperCase(Locale.ROOT));
        }

        key = NUMERIC_TOKEN.matcher(key).replaceAll(" ");
        key = WHITESPACE.matcher(key).replaceAll(" ").trim();
        if (key.isEmpty()) {
            return Optional.empty();
        }
        display = REGION_NAMES.get(key);
        if (display != null) {
            return Optional.of(display);
        }

        // Some scoreboards show both the code and its full name in one label.
        for (Map.Entry<String, String> region : REGION_ALIASES_BY_LENGTH) {
            String alias = region.getKey();
            if (alias.length() < 4 && !alias.contains(" ")) {
                continue;
            }
            if (key.startsWith(alias + " ") || key.endsWith(" " + alias) || key.contains(" " + alias + " ")) {
                return Optional.of(region.getValue());
            }
        }

        // Preserve identifiers such as "custom-zone-42" instead of stripping
        // their numeric suffix when the punctuation is normalized below.
        if (NUMBERED_REGION_IDENTIFIER.matcher(originalCandidate).matches()
                && NUMERIC_TOKEN.matcher(originalCandidate).find()) {
            return Optional.of(originalCandidate.toUpperCase(Locale.ROOT));
        }

        if (CODE.matcher(key).matches()) {
            return Optional.of(key.toUpperCase(Locale.ROOT));
        }

        if (REGION_WORDS.matcher(key).matches()) {
            return Optional.of(toTitleCase(key));
        }

        return Optional.empty();
    }

    private static String codeFromDisplayName(String displayName) {
        int codeStart = displayName.lastIndexOf('(');
        if (codeStart < 0 || !displayName.endsWith(")")) {
            return null;
        }
        String code = displayName.substring(codeStart + 1, displayName.length() - 1);
        return REGION_ALIAS_CODE.matcher(code.toLowerCase(Locale.ROOT)).matches()
                ? code
                : null;
    }

    private static String toTitleCase(String value) {
        StringBuilder result = new StringBuilder(value.length());
        for (String word : value.split(" ")) {
            if (!result.isEmpty()) {
                result.append(' ');
            }
            result.append(Character.toUpperCase(word.charAt(0)));
            if (word.length() > 1) {
                result.append(word.substring(1));
            }
        }
        return result.toString();
    }
}
