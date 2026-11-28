package dev.crain.bjteprobe.cli;

import com.googlecode.lanterna.input.CharacterPattern;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import java.util.List;

/**
 * The TUI's own input sequences, decoded next to Lanterna's: the markers of a bracketed paste. The terminal is asked
 * ({@code ESC [ ? 2004 h}) to wrap what the user pastes in {@code ESC [ 200 ~} and {@code ESC [ 201 ~}, so the TUI can
 * tell a pasted text from typed keys: a pasted Tab or line break is text, never an action.
 */
final class TuiInput {
    /** Asks the terminal to bracket pastes. */
    static final String PASTE_ON = "\u001b[?2004h";
    /** Asks it to stop. */
    static final String PASTE_OFF = "\u001b[?2004l";

    private TuiInput() {
    }

    /** The start of a paste: the keys up to {@link PasteEnd} are its text. */
    static final class PasteStart extends KeyStroke {
        PasteStart() {
            super(KeyType.Unknown, false, false, false);
        }

        @Override
        public String toString() {
            return "PasteStart";
        }
    }

    /** The end of a paste. */
    static final class PasteEnd extends KeyStroke {
        PasteEnd() {
            super(KeyType.Unknown, false, false, false);
        }

        @Override
        public String toString() {
            return "PasteEnd";
        }
    }

    /** Decodes {@code ESC [ 200 ~} as {@link PasteStart} and {@code ESC [ 201 ~} as {@link PasteEnd}. */
    static final CharacterPattern PASTE_MARKERS = sequence -> {
        String start = "\u001b[200~";
        String end = "\u001b[201~";
        int length = sequence.size();
        StringBuilder seen = new StringBuilder(length);
        for (Character c : sequence) {
            seen.append(c.charValue());
        }
        String text = seen.toString();
        if (text.equals(start)) {
            return new CharacterPattern.Matching(new PasteStart());
        }
        if (text.equals(end)) {
            return new CharacterPattern.Matching(new PasteEnd());
        }
        return start.startsWith(text) || end.startsWith(text) ? CharacterPattern.Matching.NOT_YET : null;
    };

    /** The patterns the TUI adds to the terminal's decoder. */
    static List<CharacterPattern> patterns() {
        return List.of(PASTE_MARKERS);
    }

    /**
     * The text one key in a paste stands for: its character, a line break for Enter, a tab for Tab; nothing for any
     * other key (a control key in pasted text is dropped rather than run).
     */
    static String pasted(KeyStroke key) {
        return switch (key.getKeyType()) {
            case Character -> key.isCtrlDown() ? "" : String.valueOf(key.getCharacter());
            case Enter -> "\n";
            case Tab -> "\t";
            default -> "";
        };
    }
}
