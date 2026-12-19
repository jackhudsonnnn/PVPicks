package com.p2picks.app.betbox;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * What code reads from a typed bet before any model sees it: every number with its sign and a little context (the
 * candidates Jev chooses among), spoken durations, whether a wager or "4fun" is said, spread words, and a custom
 * question's wording when it's plain enough to parse. English only (owner decision, 2026-12-18).
 */
final class BetBoxText {
    private BetBoxText() {}

    /** One number in the message: its key for Jev ({@code n0}, {@code n1}, …), value, the text and around it. */
    record Number(String key, double value, String raw, String context) {}

    private static final Map<String, Integer> WORDS = Map.ofEntries(Map.entry("one", 1), Map.entry("two", 2),
            Map.entry("three", 3), Map.entry("four", 4), Map.entry("five", 5), Map.entry("six", 6),
            Map.entry("seven", 7), Map.entry("eight", 8), Map.entry("nine", 9), Map.entry("ten", 10),
            Map.entry("eleven", 11), Map.entry("twelve", 12), Map.entry("fifteen", 15), Map.entry("twenty", 20),
            Map.entry("thirty", 30));
    private static final String WORD_ALTERNATIVES = String.join("|", WORDS.keySet().stream()
            .sorted(Comparator.comparing(String::length).reversed()).toList());
    private static final Set<String> NEGATIVE = Set.of("-", "−", "minus", "giving", "laying");
    private static final int FLAGS = Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE;

    private static final Pattern NUM = Pattern.compile(
            "(?<sign>[+\\-−]|\\b(?:minus|giving|laying|plus|getting|taking)\\s+)?(?:\\b[ou](?=\\d))?"
                    + "(?<![\\d:.])(?<num>\\d+(?:\\.\\d+)?)(?![\\d:]|fun)", FLAGS);
    /** Money slang ("a buck", "5 bucks", "$5") is read as points; replies only ever say points. */
    private static final Pattern WORD_NUM = Pattern.compile("\\b(half a|a half|a(?=\\s+(?:point|pt|buck|dollar)\\b)|"
            + WORD_ALTERNATIVES + ")\\b(?:\\s+(point|pt|bucks?|dollars?))?", FLAGS);
    /** Spoken numbers: "minus three and a half" is -3.5, "laying five" is -5 (voice-to-text writes numbers out). */
    private static final Pattern COMPOUND = Pattern.compile("(?<sign>\\b(?:minus|giving|laying|plus|getting|taking)"
            + "\\s+)?\\b(?<n>\\d+|" + WORD_ALTERNATIVES + ")\\s+and\\s+a\\s+half\\b", FLAGS);
    private static final Pattern SIGNED_WORD = Pattern.compile("\\b(?<sign>minus|giving|laying|plus|getting|taking)"
            + "\\s+(?<n>" + WORD_ALTERNATIVES + ")\\b(?!\\s+and\\s+a\\s+half)", FLAGS);
    private static final Pattern DURATION = Pattern.compile("\\b(\\d+|an?|one)\\s*(seconds?|secs?|s|minutes?|mins?|m"
            + "|hours?|hrs?|h)\\b(\\s+(turns?|to act|per turn|decisions?))?", FLAGS);
    private static final Pattern TIMER_WORDS = Pattern.compile(
            "\\b(window|timer|clock|to pick|to lock|lock|turns?|to act|seconds?|secs?)\\b", FLAGS);

    /** Every number in the text with its sign and context, the first of each value only. */
    static List<Number> numbers(String text) {
        record Found(int start, double value, String raw) {}
        List<Found> found = new ArrayList<>();
        List<int[]> covered = new ArrayList<>();
        for (Pattern pattern : List.of(COMPOUND, SIGNED_WORD)) {
            double half = pattern == COMPOUND ? 0.5 : 0;
            Matcher m = pattern.matcher(text);
            while (m.find()) {
                int start = m.start();
                if (covered.stream().anyMatch(span -> span[0] <= start && start < span[1])) continue;
                String sign = m.group("sign") == null ? "" : m.group("sign").trim().toLowerCase(Locale.ROOT);
                double value = (wordValue(m.group("n")) + half) * (NEGATIVE.contains(sign) ? -1 : 1);
                found.add(new Found(start, value, m.group().trim()));
                covered.add(new int[] {m.start(), m.end()});
            }
        }
        Matcher m = NUM.matcher(text);
        while (m.find()) {
            int start = m.start();
            if (covered.stream().anyMatch(span -> span[0] <= start && start < span[1])) continue;
            String sign = m.group("sign") == null ? "" : m.group("sign").trim().toLowerCase(Locale.ROOT);
            double value = Double.parseDouble(m.group("num")) * (NEGATIVE.contains(sign) ? -1 : 1);
            String raw = m.group().trim();
            if (start > 0 && text.charAt(start - 1) == '$') raw = "$" + raw;
            found.add(new Found(start, value, raw));
        }
        Matcher words = WORD_NUM.matcher(text);
        while (words.find()) {
            int start = words.start();
            if (covered.stream().anyMatch(span -> span[0] <= start && start < span[1])) continue;
            String word = words.group(1).toLowerCase(Locale.ROOT);
            double value = word.contains("half") ? 0.5 : word.equals("a") ? 1 : WORDS.get(word);
            found.add(new Found(start, value, words.group()));
        }
        found.sort(Comparator.comparingInt(Found::start));
        List<Number> out = new ArrayList<>();
        Set<Double> seen = new HashSet<>();
        for (Found f : found) {
            if (!seen.add(f.value())) continue;
            int from = Math.max(0, f.start() - 28);
            int to = Math.min(text.length(), f.start() + f.raw().length() + 28);
            out.add(new Number("n" + out.size(), f.value(), f.raw(), text.substring(from, to).replace('\n', ' ')));
        }
        return out;
    }

    private static double wordValue(String n) {
        return n.chars().allMatch(Character::isDigit) ? Double.parseDouble(n) : WORDS.get(n.toLowerCase(Locale.ROOT));
    }

    /** The pick window and a card game's turn timer said in the text, in seconds (null when not said). */
    record Durations(Integer window, Integer turn) {}

    static Durations durations(String text) {
        Integer window = null, turn = null;
        Matcher m = DURATION.matcher(text);
        while (m.find()) {
            String count = m.group(1).toLowerCase(Locale.ROOT);
            int n = count.equals("a") || count.equals("an") || count.equals("one") ? 1 : Integer.parseInt(count);
            String unit = m.group(2).toLowerCase(Locale.ROOT);
            // A bare "3s" is slang for threes; "30s" or "5s to pick" is a time.
            if (unit.equals("s") && n < 10 && m.group(3) == null && !TIMER_WORDS.matcher(text).find()) continue;
            int seconds = n * switch (unit.charAt(0)) {
                case 'm' -> 60;
                case 'h' -> 3600;
                default -> 1;
            };
            if (m.group(3) != null) turn = seconds;
            else window = seconds;
        }
        return new Durations(window, turn);
    }

    /** "4fun", "for fun", "no points": the bet has nothing at stake. */
    static final Pattern FOR_FUN = Pattern.compile("\\b(4\\s*fun|for\\s+fun|just\\s+for\\s+fun|no\\s+points|nothing\\s+on"
            + "\\s+it|no\\s+stakes?|free)\\b", FLAGS);

    /** Words that state a wager: "for a point", "2 pts", ", 3 points", "3 points each", "ante 1.5", "$5", "5 bucks". */
    static final Pattern WAGER_SAID = Pattern.compile(
            "\\bfor\\s+(a|an|half\\s+a|one|two|three|four|five|ten|\\d+(\\.\\d+)?)\\s*(points?|pts?)\\b"
                    + "|\\b\\d+(\\.\\d+)?\\s*pts?\\b"
                    + "|[,;]\\s*(a|an|half\\s+a|one|two|three|four|five|ten|\\d+(\\.\\d+)?)\\s*(points?|pts?)\\b"
                    + "|\\b(a|\\d+(\\.\\d+)?)\\s*(points?|pts?)\\s+(each|apiece|a\\s+piece|a\\s+head)\\b"
                    + "|\\b(stake|wager|ante|big\\s+blind|bb)\\s*(of\\s*)?\\d"
                    + "|\\$\\s*\\d|\\b(a|\\d+(\\.\\d+)?|one|two|three|four|five|ten)\\s*(bucks?|dollars?)\\b", FLAGS);

    private static final Pattern SPREAD_WORDS = Pattern.compile("\\b(laying|lay|giving|getting|taking)\\b", FLAGS);
    private static final Pattern TOTAL_WORDS = Pattern.compile("\\b(over|under|o/u|total|totals|combined|o\\d|u\\d)\\b",
            FLAGS);

    /** "Ravens laying five and a half": giving or getting points with no over/under word means a spread. */
    static boolean spreadWordsOnly(String text) {
        return SPREAD_WORDS.matcher(text).find() && !TOTAL_WORDS.matcher(text).find();
    }

    private static final Pattern YES_NO = Pattern.compile(
            "^(will|does|do|is|are|can|did|has|have|should|would|could|was|were)\\b", FLAGS);
    private static final Pattern STAKE = Pattern.compile(
            "\\b(\\d+(\\.\\d+)?|half a|a|one|two|three|four|five)\\s*(points?|pts?)\\b.*$", FLAGS);
    private static final Pattern LEAD = Pattern.compile("^\\s*(4\\s*fun|for fun|just for fun|no points)\\s*[:,-]\\s*",
            FLAGS);
    private static final Pattern OPTION_SPLIT = Pattern.compile(",|\\bor\\b", FLAGS);

    /** A custom question and its options parsed by plain code, or null when it can't tell. */
    record Custom(String question, List<String> choices) {}

    static Custom customQuestion(String text) {
        String t = LEAD.matcher(text.strip()).replaceFirst("");
        int mark = t.indexOf('?');
        boolean asked = mark >= 0;
        String questionPart = asked ? t.substring(0, mark) : t;
        List<String> options = null;
        int colon = questionPart.indexOf(':');
        if (colon >= 0) {
            String tail = STAKE.matcher(questionPart.substring(colon + 1)).replaceFirst("");
            List<String> split = new ArrayList<>();
            for (String option : OPTION_SPLIT.split(tail)) {
                String cleaned = strip(option, " .");
                if (!cleaned.isEmpty()) split.add(cleaned);
            }
            if (split.size() >= 2) {
                options = split;
                questionPart = questionPart.substring(0, colon);
            }
        }
        String question = strip(questionPart, " ,.");
        if (question.isEmpty() || (!asked && options == null)) return null;
        if (options == null) {
            if (!YES_NO.matcher(question).find()) return null;
            options = List.of("Yes", "No");
        }
        question = Character.toUpperCase(question.charAt(0)) + question.substring(1);
        return new Custom(question.endsWith("?") ? question : question + "?", List.copyOf(options));
    }

    private static final Set<String> YES = Set.of("yes", "y", "yeah", "yep");
    private static final Set<String> NO = Set.of("no", "n", "nope");
    private static final Set<String> FILLER = Set.of("the", "a", "an", "and", "or", "of", "to", "will", "it", "is");
    private static final Pattern WORD = Pattern.compile("[a-z0-9.']+");

    /** Whether a custom question's options are Yes/No, or every word of every option is in the message. */
    static boolean choicesFromMessage(List<String> choices, String message) {
        if (choices.size() == 2) {
            List<String> first = words(choices.get(0)), second = words(choices.get(1));
            if (!first.isEmpty() && !second.isEmpty() && YES.contains(first.getFirst()) && NO.contains(second.getFirst())) {
                return true;
            }
        }
        Set<String> said = new HashSet<>(words(message));
        return choices.stream().allMatch(choice -> said.containsAll(words(choice)));
    }

    /** Words that say nothing about what a question is about (a question about "the bet" is about nothing). */
    private static final Set<String> FUNCTION = Set.of("be", "are", "was", "were", "been", "do", "does", "did", "who",
            "what", "which", "when", "how", "why", "we", "you", "they", "them", "their", "this", "that", "there", "than",
            "more", "less", "any", "in", "on", "at", "for", "by", "with", "from", "bet", "bets", "betting", "let's",
            "lets", "let", "something", "anything", "someone", "anyone", "yes", "no", "happen", "happens");

    /**
     * Whether a question the wording model wrote is about something the player said: it shares a word with the
     * message beyond words that say nothing on their own ("will", "the", "bet"). Guards against a question made up for
     * a message with none in it ("let's bet" is not "Will it rain tomorrow?").
     */
    static boolean groundedIn(String question, String message) {
        Set<String> said = new HashSet<>();
        for (String word : words(message)) said.add(trimDots(word));
        return words(question).stream().map(BetBoxText::trimDots)
                .anyMatch(word -> !word.isEmpty() && !FUNCTION.contains(word) && said.contains(word));
    }

    private static String trimDots(String word) {
        return word.replaceAll("^\\.+|\\.+$", "");
    }

    private static List<String> words(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = WORD.matcher(text.toLowerCase(Locale.ROOT));
        while (m.find()) if (!FILLER.contains(m.group())) out.add(m.group());
        return out;
    }

    private static final Pattern EMAIL = Pattern.compile("[\\w.+-]+@[\\w-]+(\\.[\\w-]+)+");

    /** The message as the bet entry log keeps it: email addresses replaced (no emails in the log). */
    static String forLog(String message) {
        return EMAIL.matcher(message).replaceAll("[email]");
    }

    private static String strip(String text, String chars) {
        int from = 0, to = text.length();
        while (from < to && chars.indexOf(text.charAt(from)) >= 0) from++;
        while (to > from && chars.indexOf(text.charAt(to - 1)) >= 0) to--;
        return text.substring(from, to);
    }
}
