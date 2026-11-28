package dev.crain.bjteprobe.cli;

import java.util.ArrayList;
import java.util.List;

/**
 * The TUI's editor buffer: the text of a {@code .query} file as lines, a cursor, and whether it changed since it was
 * read or saved. {@link #text()} gives back exactly the text {@link #load} was given when nothing was edited: line
 * breaks are kept as the file had them ({@code \r\n} when every line ends so, else {@code \n}, with any other
 * {@code \r} kept as a character), and so is a last line break or its absence. Used on the UI thread only.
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
        row = clamp(newRow, 0, lines.size() - 1);
        column = whole(clamp(newColumn, 0, lines.get(row).length()));
        goal = column;
    }

    void insert(char c) {
        lines.get(row).insert(column, c);
        column++;
        goal = column;
        changed();
    }

    void insert(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\n') {
                newline();
            } else {
                insert(c);
            }
        }
    }

    void newline() {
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
        row = Math.max(0, row - by);
        column = whole(Math.min(goal, lines.get(row).length()));
    }

    void down(int by) {
        row = Math.min(lines.size() - 1, row + by);
        column = whole(Math.min(goal, lines.get(row).length()));
    }

    /** {@code at}, or one back if it falls between the two halves of a surrogate pair: the cursor never splits one. */
    private int whole(int at) {
        StringBuilder line = lines.get(row);
        return at > 0 && at < line.length() && Character.isLowSurrogate(line.charAt(at)) && Character.isHighSurrogate(line.charAt(at - 1)) ? at - 1 : at;
    }

    void home() {
        column = 0;
        goal = 0;
    }

    void end() {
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

    private static int clamp(int value, int low, int high) {
        return Math.max(low, Math.min(high, value));
    }
}
