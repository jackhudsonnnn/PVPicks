package com.p2picks.app.betbox;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * The two outside models the bet box asks, behind one interface so either can be swapped (PENDING: Jev is early
 * access). Jev only judges: it picks among choices code wrote, or says how likely a yes/no is; it never writes values.
 * The wording model only writes a custom question and its options, when code can't parse them from the message.
 */
interface BetBoxModels {
    /** One question for Jev: {@code choice} among {@code criteria} (key → what it means), or {@code noul} (yes/no). */
    record Question(String type, String instructions, Map<String, String> criteria) {
        static Question choice(String instructions, Map<String, String> criteria) {
            return new Question("choice", instructions, criteria);
        }

        static Question yesNo(String instructions) {
            return new Question("noul", instructions, null);
        }
    }

    /**
     * Jev's answer: the chosen key with its probability (and every key's), or for a yes/no the probability of yes.
     * {@code refused} when Jev declined to answer.
     */
    record Answer(String choice, Map<String, Double> probabilities, double confidence, double yes, boolean refused) {
        static final Answer NONE = new Answer(null, Map.of(), 0, 0, false);

        /** The probability Jev gave {@code key} (its confidence when it gave no table). */
        double p(String key) {
            if (key == null) return 0;
            Double p = probabilities.get(key);
            return p != null ? p : key.equals(choice) ? confidence : 0;
        }
    }

    /** A custom question and its options as the wording model wrote them; either may be missing. */
    record Wording(String question, List<String> choices) {}

    /** Whether the models can be asked at all (an API key is set). */
    boolean configured();

    /** Jev's answers by question id; questions run in parallel on Jev's side. */
    Map<String, Answer> decide(String state, Map<String, Question> questions) throws Unavailable;

    /** The wording model's custom question for {@code message}, empty when it wrote none. */
    Optional<Wording> word(String message) throws Unavailable;

    /** A model couldn't be reached or answered unusably; the bet box answers that typing isn't available. */
    final class Unavailable extends Exception {
        Unavailable(String message) {
            super(message);
        }

        Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
