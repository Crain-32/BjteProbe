package dev.crain.bjteprobe.cli;

import java.util.ArrayList;
import java.util.List;

/**
 * The TUI's editor buffer: the text of a {@code .query} file as lines, a cursor, a selection (from an anchor to the
 * cursor), an undo history, and whether it changed since it was read or saved. {@link #text()} gives back exactly the
 * text {@link #load} was given when nothing was edited: line breaks are kept as the file had them ({@code \r\n} when
 * every line ends so, else {@code \n}, with any other {@code \r} kept as a character), and so is a last line break or
 * its absence. Used on the UI thread only.
 */
final class TuiBuffer {
    private final List<StringBuilder> lines = new ArrayList<>();
    private String separator = "\n";
    private int row;
    private int column;
    /** The column the cursor wants on vertical moves, kept across shorter lines. */
    private int goal;
    private boolean modified;
    private long version;
    /** The other end of the selection, as an offset into {@link #text()}; -1 when nothing is selected. */
    private int anchor = -1;
    /** The states before each edit, newest last, and those undone, newest last. */
    private final java.util.ArrayDeque<State> undo = new java.util.ArrayDeque<>();
    private final java.util.ArrayDeque<State> redo = new java.util.ArrayDeque<>();
    /** Whether the last edit was a typed character that the next one may join in one undo step. */
    private boolean typing;
    /** At most this many undo steps are kept. */
    static final int UNDO_STEPS = 500;

    /** The text and the cursor, as one undo step restores them. */
    private record State(String text, int cursor, boolean modified) {
    }

    TuiBuffer() {
        load("");
    }

    /** Replaces the text; the buffer is unmodified, the cursor at the start. */
    void load(String text) {
        lines.clear();
        String[] parts = text.split("\n", -1);
        boolean crlf = parts.length > 1;
        for (int i = 0; i < parts.length - 1 && crlf; i++) {
            crlf = parts[i].endsWith("\r");
        }
        separator = crlf ? "\r\n" : "\n";
        for (int i = 0; i < parts.length; i++) {
            String line = parts[i];
            if (crlf && i < parts.length - 1) {
                line = line.substring(0, line.length() - 1);
            }
            lines.add(new StringBuilder(line));
        }
        row = 0;
        column = 0;
        goal = 0;
        modified = false;
        version++;
        anchor = -1;
        undo.clear();
        redo.clear();
        typing = false;
    }

    /** The text, as it would be saved. */
    String text() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                text.append(separator);
            }
            text.append(lines.get(i));
        }
        return text.toString();
    }

    int lineCount() {
        return lines.size();
    }

    String line(int index) {
        return lines.get(index).toString();
    }

    int row() {
        return row;
    }

    int column() {
        return column;
    }

    boolean modified() {
        return modified;
    }

    /** Counts every change of the text, so a view can tell its copy is stale. */
    long version() {
        return version;
    }

    void saved() {
        modified = false;
        typing = false;
        // Undoing or redoing to any other state now gives a text that differs from the file.
        for (java.util.ArrayDeque<State> states : List.of(undo, redo)) {
            List<State> all = new ArrayList<>(states);
            states.clear();
            all.forEach(state -> states.addLast(new State(state.text(), state.cursor(), true)));
        }
    }

    /** The offset into {@link #text()} where line {@code index} starts. */
    int lineOffset(int index) {
        int offset = 0;
        for (int i = 0; i < index && i < lines.size(); i++) {
            offset += lines.get(i).length() + separator.length();
        }
        return offset;
    }

    /** The cursor as an offset into {@link #text()}: what {@code SourceText} and the parser's spans count (UTF-16 units). */
    int offset() {
        int offset = 0;
        for (int i = 0; i < row; i++) {
            offset += lines.get(i).length() + separator.length();
        }
        return offset + column;
    }

    /** Moves the cursor to {@code offset} into {@link #text()}, clamped to the text. */
    void moveToOffset(int offset) {
        typing = false;
        int left = Math.max(0, offset);
        for (int i = 0; i < lines.size(); i++) {
            int length = lines.get(i).length();
            if (left <= length || i == lines.size() - 1) {
                row = i;
                column = whole(Math.min(left, length));
                goal = column;
                return;
            }
            left -= length + separator.length();
            if (left < 0) {
                row = i;
                column = length;
                goal = column;
                return;
            }
        }
    }

    void moveTo(int newRow, int newColumn) {
        typing = false;
        row = clamp(newRow, 0, lines.size() - 1);
        column = whole(clamp(newColumn, 0, lines.get(row).length()));
        goal = column;
    }

    void insert(char c) {
        boolean joins = typing && !Character.isWhitespace(c);
        if (!joins) {
            remember();
        }
        replaceSelection();
        typing = true;
        insertRaw(c);
    }

    private void insertRaw(char c) {
        lines.get(row).insert(column, c);
        column++;
        goal = column;
        changed();
    }

    /**
     * Inserts {@code text} as one undo step, replacing the selection: a line break ({@code \n}, {@code \r\n} or a lone
     * {@code \r}) starts a new line, and any other character is kept.
     */
    void insert(String text) {
        remember();
        replaceSelection();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                continue;
            }
            if (c == '\n' || c == '\r') {
                newlineRaw();
            } else {
                insertRaw(c);
            }
        }
    }

    void newline() {
        remember();
        replaceSelection();
        newlineRaw();
    }

    private void newlineRaw() {
        StringBuilder line = lines.get(row);
        String rest = line.substring(column);
        line.setLength(column);
        lines.add(row + 1, new StringBuilder(rest));
        row++;
        column = 0;
        goal = 0;
        changed();
    }

    void backspace() {
        if (hasSelection()) {
            deleteSelection();
            return;
        }
        // An anchor left on the cursor (Shift-Home at a line's start) mustn't become a selection when the cursor moves.
        anchor = -1;
        if (column == 0 && row == 0) {
            return;
        }
        remember();
        if (column > 0) {
            int from = column - 1;
            // A surrogate pair goes as one character.
            if (from > 0 && Character.isLowSurrogate(lines.get(row).charAt(from)) && Character.isHighSurrogate(lines.get(row).charAt(from - 1))) {
                from--;
            }
            lines.get(row).delete(from, column);
            column = from;
        } else if (row > 0) {
            StringBuilder previous = lines.get(row - 1);
            column = previous.length();
            previous.append(lines.remove(row));
            row--;
        } else {
            return;
        }
        goal = column;
        changed();
    }

    void delete() {
        if (hasSelection()) {
            deleteSelection();
            return;
        }
        anchor = -1;
        if (row == lines.size() - 1 && column == lines.get(row).length()) {
            return;
        }
        remember();
        StringBuilder line = lines.get(row);
        if (column < line.length()) {
            int to = column + 1;
            if (to < line.length() && Character.isHighSurrogate(line.charAt(column)) && Character.isLowSurrogate(line.charAt(to))) {
                to++;
            }
            line.delete(column, to);
        } else if (row < lines.size() - 1) {
            line.append(lines.remove(row + 1));
        } else {
            return;
        }
        changed();
    }

    void left() {
        typing = false;
        if (column > 0) {
            column--;
            if (column > 0 && Character.isLowSurrogate(lines.get(row).charAt(column)) && Character.isHighSurrogate(lines.get(row).charAt(column - 1))) {
                column--;
            }
        } else if (row > 0) {
            row--;
            column = lines.get(row).length();
        }
        goal = column;
    }

    void right() {
        typing = false;
        StringBuilder line = lines.get(row);
        if (column < line.length()) {
            column++;
            if (column < line.length() && Character.isLowSurrogate(line.charAt(column)) && Character.isHighSurrogate(line.charAt(column - 1))) {
                column++;
            }
        } else if (row < lines.size() - 1) {
            row++;
            column = 0;
        }
        goal = column;
    }

    void up(int by) {
        typing = false;
        row = Math.max(0, row - by);
        column = whole(Math.min(goal, lines.get(row).length()));
    }

    void down(int by) {
        typing = false;
        row = Math.min(lines.size() - 1, row + by);
        column = whole(Math.min(goal, lines.get(row).length()));
    }

    /** {@code at}, or one back if it falls between the two halves of a surrogate pair: the cursor never splits one. */
    private int whole(int at) {
        StringBuilder line = lines.get(row);
        return at > 0 && at < line.length() && Character.isLowSurrogate(line.charAt(at)) && Character.isHighSurrogate(line.charAt(at - 1)) ? at - 1 : at;
    }

    void home() {
        typing = false;
        column = 0;
        goal = 0;
    }

    void end() {
        typing = false;
        column = lines.get(row).length();
        goal = column;
    }

    void top() {
        moveTo(0, 0);
    }

    void bottom() {
        row = lines.size() - 1;
        end();
    }

    private void changed() {
        modified = true;
        version++;
    }

    // ---- the selection ----

    /** Starts a selection at the cursor, unless one is under way: a move then extends it. */
    void mark() {
        typing = false;
        if (anchor < 0) {
            anchor = offset();
        }
    }

    /** Ends the selection, leaving the text as it is. */
    void unmark() {
        anchor = -1;
    }

    /** Selects the whole text, the cursor at its end. */
    void selectAll() {
        anchor = 0;
        bottom();
    }

    boolean hasSelection() {
        return anchor >= 0 && anchor != offset();
    }

    /** The selection's start and end offsets into {@link #text()}, start first; empty when nothing is selected. */
    java.util.Optional<int[]> selection() {
        if (!hasSelection()) {
            return java.util.Optional.empty();
        }
        int here = offset();
        return java.util.Optional.of(new int[] {Math.min(anchor, here), Math.max(anchor, here)});
    }

    /** The selected text, as {@link #text()} has it (with its line breaks); empty when nothing is selected. */
    String selected() {
        return selection().map(range -> text().substring(range[0], range[1])).orElse("");
    }

    /** Deletes the selected text, as one undo step. */
    void deleteSelection() {
        if (!hasSelection()) {
            anchor = -1;
            return;
        }
        remember();
        replaceSelection();
    }

    /**
     * Removes the selected text, if any, the cursor where it began; part of the edit under way (no undo step of its
     * own).
     */
    private void replaceSelection() {
        java.util.Optional<int[]> range = selection();
        anchor = -1;
        if (range.isEmpty()) {
            return;
        }
        String text = text();
        int start = range.get()[0];
        int end = range.get()[1];
        String rest = text.substring(0, start) + text.substring(end);
        reload(rest);
        moveToOffset(start);
        changed();
    }

    /** Replaces the lines with {@code text}, keeping the line separator, the history and the modified flag. */
    private void reload(String text) {
        lines.clear();
        int from = 0;
        while (true) {
            int at = text.indexOf(separator, from);
            if (at < 0) {
                lines.add(new StringBuilder(text.substring(from)));
                break;
            }
            lines.add(new StringBuilder(text.substring(from, at)));
            from = at + separator.length();
        }
        row = Math.min(row, lines.size() - 1);
        column = Math.min(column, lines.get(row).length());
    }

    /** Deletes from the cursor back to the start of its line (Ctrl-U), or the selection; nothing at a line's start. */
    void deleteToLineStart() {
        if (hasSelection()) {
            deleteSelection();
            return;
        }
        if (column == 0) {
            anchor = -1;
            return;
        }
        anchor = offset() - column;
        deleteSelection();
    }

    // ---- words ----

    private static boolean wordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_';
    }

    /** The offset of the start of the word before the cursor (Alt-Left), crossing a line break. */
    private int wordStart() {
        String text = text();
        int at = offset();
        while (at > 0 && Character.isWhitespace(text.charAt(at - 1))) {
            at--;
        }
        if (at > 0 && wordChar(text.charAt(at - 1))) {
            while (at > 0 && wordChar(text.charAt(at - 1))) {
                at--;
            }
        } else {
            while (at > 0 && !wordChar(text.charAt(at - 1)) && !Character.isWhitespace(text.charAt(at - 1))) {
                at--;
            }
        }
        return at;
    }

    /** The offset of the end of the word after the cursor (Alt-Right), crossing a line break. */
    private int wordEnd() {
        String text = text();
        int at = offset();
        while (at < text.length() && Character.isWhitespace(text.charAt(at))) {
            at++;
        }
        if (at < text.length() && wordChar(text.charAt(at))) {
            while (at < text.length() && wordChar(text.charAt(at))) {
                at++;
            }
        } else {
            while (at < text.length() && !wordChar(text.charAt(at)) && !Character.isWhitespace(text.charAt(at))) {
                at++;
            }
        }
        return at;
    }

    void wordLeft() {
        moveToOffset(wordStart());
    }

    void wordRight() {
        moveToOffset(wordEnd());
    }

    /** Deletes the word before the cursor (Alt-Backspace, Ctrl-W), or the selection. */
    void deleteWordBack() {
        if (hasSelection()) {
            deleteSelection();
            return;
        }
        int start = wordStart();
        if (start == offset()) {
            return;
        }
        anchor = start;
        deleteSelection();
    }

    /** Deletes the word after the cursor (Alt-Delete), or the selection. */
    void deleteWordForward() {
        if (hasSelection()) {
            deleteSelection();
            return;
        }
        int end = wordEnd();
        if (end == offset()) {
            return;
        }
        int here = offset();
        moveToOffset(end);
        anchor = here;
        deleteSelection();
    }

    /** The identifier the cursor is in or just after, and its start offset; empty when there is none. */
    java.util.Optional<java.util.Map.Entry<Integer, String>> wordAtCursor() {
        StringBuilder line = lines.get(row);
        int start = column;
        while (start > 0 && wordChar(line.charAt(start - 1))) {
            start--;
        }
        int end = column;
        while (end < line.length() && wordChar(line.charAt(end))) {
            end++;
        }
        return start == end ? java.util.Optional.empty() : java.util.Optional.of(java.util.Map.entry(offset() - column
                + start, line.substring(start, end)));
    }

    // ---- undo ----

    /** Records the state before an edit, as one undo step; forgets what was undone. */
    private void remember() {
        typing = false;
        undo.addLast(new State(text(), offset(), modified));
        if (undo.size() > UNDO_STEPS) {
            undo.removeFirst();
        }
        redo.clear();
    }

    boolean canUndo() {
        return !undo.isEmpty();
    }

    boolean canRedo() {
        return !redo.isEmpty();
    }

    /** Puts back the text and cursor before the last edit; false when there is none. */
    boolean undo() {
        return restore(undo, redo);
    }

    /** Does again the last edit undone; false when there is none. */
    boolean redo() {
        return restore(redo, undo);
    }

    private boolean restore(java.util.ArrayDeque<State> from, java.util.ArrayDeque<State> to) {
        if (from.isEmpty()) {
            return false;
        }
        State state = from.removeLast();
        to.addLast(new State(text(), offset(), modified));
        reload(state.text());
        moveToOffset(state.cursor());
        anchor = -1;
        typing = false;
        version++;
        modified = state.modified();
        return true;
    }

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }
}
