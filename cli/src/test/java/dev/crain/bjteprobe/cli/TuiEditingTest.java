package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.DefaultKeyDecodingProfile;
import com.googlecode.lanterna.input.InputDecoder;
import com.googlecode.lanterna.input.KeyStroke;
import com.googlecode.lanterna.input.KeyType;
import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The editor as a text field (docs/cli.md, "Editing"): Shift with a move selects, Ctrl-A selects all, Ctrl-C / Ctrl-X /
 * Ctrl-V copy, cut and paste through the clipboard, Ctrl-Z / Ctrl-Y undo and redo, Alt-Backspace, Ctrl-W and Ctrl-U
 * delete a word or to the line's start, and a bracketed paste lands as text. No scan is needed.
 */
class TuiEditingTest {
    static final String TEXT = "from bean b select b.name\nexists bean b\n";

    @TempDir
    Path dir;

    /** What reached the terminal as OSC 52 copies, decoded. */
    private final List<String> copied = new CopyOnWriteArrayList<>();

    private TuiDriver start(String... args) {
        return TuiDriver.start(new TerminalSize(100, 30), tui -> tui.clipboard(new TuiClipboard(sequence -> {
            String prefix = "\u001b]52;c;";
            assertThat(sequence).startsWith(prefix).endsWith("\u0007");
            copied.add(new String(Base64.getDecoder().decode(sequence.substring(prefix.length(),
                    sequence.length() - 1)), StandardCharsets.UTF_8));
        }, Optional.empty())), dir, args);
    }

    @Test
    void shiftArrowsSelectAndCtrlCCopiesCtrlXCutsCtrlVPastes() {
        Cli.write(dir.resolve("q.query"), TEXT);
        try (TuiDriver tui = start("--query-file", "q.query")) {
            tui.times(4, KeyType.ArrowRight);
            tui.shift(KeyType.ArrowRight).shift(KeyType.ArrowRight).shift(KeyType.ArrowRight).shift(KeyType.ArrowRight)
                    .shift(KeyType.ArrowRight);
            assertThat(tui.settle().selected()).isEqualTo(" bean");
            // The editor's header counts it.
            assertThat(tui.screen()).contains("editor: q.query · line 1, column 10 · 5 characters selected");
            tui.ctrl('c');
            Tui.Snapshot copy = tui.await("copied", s -> s.message().startsWith("copied"));
            assertThat(copy.message()).isEqualTo("copied 5 characters: OSC 52 to the terminal (if nothing arrives, "
                    + "the terminal doesn't allow OSC 52)");
            assertThat(copied).containsExactly(" bean");
            assertThat(copy.buffer()).isEqualTo(TEXT);

            tui.ctrl('x');
            Tui.Snapshot cut = tui.await("cut", s -> s.message().startsWith("cut"));
            assertThat(cut.buffer()).isEqualTo("from b select b.name\nexists bean b\n");
            assertThat(cut.selected()).isEmpty();
            assertThat(cut.modified()).isTrue();

            // Paste at the end of the second line.
            tui.key(KeyType.ArrowDown).key(KeyType.End).ctrl('v');
            assertThat(tui.await("pasted", s -> s.message().startsWith("pasted")).buffer())
                    .isEqualTo("from b select b.name\nexists bean b bean\n");

            // Undo the paste, then the cut; redo the cut.
            tui.ctrl('z');
            assertThat(tui.await("undone", s -> s.buffer().equals("from b select b.name\nexists bean b\n")).message())
                    .isEqualTo("undone");
            tui.ctrl('z');
            Tui.Snapshot back = tui.await("undone twice", s -> s.buffer().equals(TEXT));
            assertThat(back.message()).isEqualTo("undone: the buffer is as it was opened");
            assertThat(back.modified()).isFalse();
            tui.ctrl('y');
            assertThat(tui.await("redone", s -> s.message().equals("redone")).buffer())
                    .isEqualTo("from b select b.name\nexists bean b\n");
            tui.ctrl('z');
            tui.ctrl('z');
            assertThat(tui.await("nothing to undo", s -> s.message().equals("nothing to undo")).buffer())
                    .isEqualTo(TEXT);
        }
    }

    @Test
    void ctrlCWithNothingSelectedSaysSoAndQuitIsCtrlQ() {
        try (TuiDriver tui = start()) {
            tui.ctrl('c');
            assertThat(tui.await("hint", s -> s.message().startsWith("nothing selected")).message())
                    .isEqualTo("nothing selected to copy: Shift with an arrow selects, Ctrl-A selects all (Ctrl-Q "
                    + "quits)");
            assertThat(tui.finished()).isFalse();
            tui.ctrl('x');
            assertThat(tui.await("cut hint", s -> s.message().startsWith("nothing selected to cut")).message())
                    .contains("Ctrl-B cancels a run");
            tui.ctrl('d');
            assertThat(tui.await("drop hint", s -> s.message().startsWith("Ctrl-D")).message())
                    .isEqualTo("Ctrl-D no longer drops a scan: F8 drops the active one, Delete the one selected in "
                    + "the scans pane");
            tui.ctrl('v');
            assertThat(tui.await("paste hint", s -> s.message().startsWith("nothing copied")).message())
                    .contains("Cmd-V");
            tui.ctrl('q');
            tui.join();
            assertThat(tui.finished()).isTrue();
        }
    }

    @Test
    void ctrlASelectsAllAndBackspaceDeletesItInOneUndoableStep() {
        Cli.write(dir.resolve("q.query"), TEXT);
        try (TuiDriver tui = start("--query-file", "q.query")) {
            tui.key(KeyType.Tab).ctrl('a');
            Tui.Snapshot all = tui.await("all", s -> s.selected().equals(TEXT));
            assertThat(all.focus()).isEqualTo(Tui.Pane.EDITOR);
            assertThat(all.message()).isEqualTo("selected all: Backspace deletes it, Ctrl-C copies it");
            tui.key(KeyType.Backspace);
            assertThat(tui.await("emptied", s -> s.buffer().isEmpty()).modified()).isTrue();
            tui.ctrl('z');
            assertThat(tui.await("back", s -> s.buffer().equals(TEXT)).modified()).isFalse();
            // Delete removes a selection too; typing replaces one.
            tui.ctrl('a').key(KeyType.Delete);
            tui.await("deleted", s -> s.buffer().isEmpty());
            tui.ctrl('z').ctrl('a').type("x");
            assertThat(tui.await("replaced", s -> s.buffer().equals("x")).selected()).isEmpty();
        }
    }

    @Test
    void shiftHomeEndAndShiftUpDownSelectAcrossLines() {
        Cli.write(dir.resolve("q.query"), TEXT);
        try (TuiDriver tui = start("--query-file", "q.query")) {
            tui.shift(KeyType.End);
            assertThat(tui.settle().selected()).isEqualTo("from bean b select b.name");
            tui.shift(KeyType.ArrowDown);
            assertThat(tui.settle().selected()).isEqualTo("from bean b select b.name\nexists bean b");
            tui.shift(KeyType.Home);
            assertThat(tui.settle().selected()).isEqualTo("from bean b select b.name\n");
            // A move without Shift ends the selection.
            tui.key(KeyType.ArrowRight);
            assertThat(tui.settle().selected()).isEmpty();
            // Ctrl-Shift-End selects to the end of the text; Alt-Shift-Left, the word before.
            tui.key(new KeyStroke(KeyType.Home, true, false)).shiftCtrl(KeyType.End);
            assertThat(tui.settle().selected()).isEqualTo(TEXT);
            tui.key(new KeyStroke(KeyType.Home, true, false)).key(KeyType.End)
                    .key(new KeyStroke(KeyType.ArrowLeft, false, true, true));
            assertThat(tui.settle().selected()).isEqualTo("name");
        }
    }

    @Test
    void altBackspaceAndCtrlWDeleteAWordAndCtrlUToTheLinesStart() {
        try (TuiDriver tui = start()) {
            tui.type("from bean b where b.name");
            tui.alt(KeyType.Backspace);
            assertThat(tui.await("word", s -> s.buffer().equals("from bean b where b.")).modified()).isTrue();
            tui.ctrl('w');
            assertThat(tui.await("dot", s -> s.buffer().equals("from bean b where b")).buffer())
                    .isEqualTo("from bean b where b");
            tui.ctrl('w');
            tui.await("b", s -> s.buffer().equals("from bean b where "));
            // Alt-Left and Alt-Right move by word, as do Alt-b and Alt-f (what macOS terminals send for Option with an
            // arrow).
            tui.alt(KeyType.ArrowLeft).alt(KeyType.ArrowLeft);
            assertThat(tui.settle().column()).isEqualTo("from bean ".length());
            tui.alt('b');
            assertThat(tui.settle().column()).isEqualTo("from ".length());
            tui.alt('f');
            assertThat(tui.settle().column()).isEqualTo("from bean".length());
            // Alt-d and Alt-Delete delete the word after the cursor.
            tui.alt('d');
            assertThat(tui.await("after", s -> s.buffer().equals("from bean where ")).buffer())
                    .isEqualTo("from bean where ");
            tui.key(KeyType.End).ctrl('u');
            assertThat(tui.await("line", s -> s.buffer().isEmpty()).buffer()).isEmpty();
            tui.ctrl('z');
            assertThat(tui.await("undone", s -> s.buffer().equals("from bean where ")).buffer())
                    .isEqualTo("from bean where ");
        }
    }

    @Test
    void theWordKeysWithAltAreNotTakenForEscThenTheKey() {
        assertThat(Tui.keys(new KeyStroke(KeyType.Backspace, false, true))).hasSize(1);
        assertThat(Tui.keys(new KeyStroke(KeyType.ArrowLeft, false, true, true))).hasSize(1);
        assertThat(Tui.keys(new KeyStroke('b', false, true))).hasSize(1);
        assertThat(Tui.keys(new KeyStroke('f', false, true))).hasSize(1);
        assertThat(Tui.keys(new KeyStroke('d', false, true))).hasSize(1);
        // Others still are: Esc, then the key.
        assertThat(Tui.keys(new KeyStroke(KeyType.F5, false, true))).extracting(KeyStroke::getKeyType)
                .containsExactly(KeyType.Escape, KeyType.F5);
        assertThat(Tui.keys(new KeyStroke('x', false, true))).extracting(KeyStroke::getKeyType)
                .containsExactly(KeyType.Escape, KeyType.Character);
    }

    @Test
    void aBracketedPasteLandsAsTextInTheEditorWhateverPaneHasTheFocus() {
        try (TuiDriver tui = start()) {
            // From the results pane: a Tab or a line break in the paste is text, not a pane switch or an action.
            tui.key(KeyType.Tab);
            assertThat(tui.settle().focus()).isEqualTo(Tui.Pane.RESULTS);
            String pasted = "with domain spring {\n\tfrom bean b select b.name\n}\n";
            tui.paste(pasted);
            Tui.Snapshot after = tui.await("pasted", s -> s.buffer().equals(pasted));
            assertThat(after.focus()).isEqualTo(Tui.Pane.EDITOR);
            assertThat(after.message()).isEqualTo("pasted 3 lines (50 characters)");
            assertThat(after.outcome()).isEmpty();
            // One undo step takes it all back.
            tui.ctrl('z');
            assertThat(tui.await("undone", s -> s.buffer().isEmpty()).buffer()).isEmpty();
            // Keys that would be actions are text in a paste: Ctrl keys are dropped, F5 doesn't run.
            tui.key(new TuiInput.PasteStart()).key(new KeyStroke('a', false, false)).key(KeyType.F5).ctrl('q')
                    .key(new KeyStroke('b', false, false))
                    .key(new TuiInput.PasteEnd());
            Tui.Snapshot keys = tui.await("ab", s -> s.buffer().equals("ab"));
            assertThat(keys.quit()).isFalse();
            assertThat(keys.outcome()).isEmpty();
            // In a question, the paste's first line is the answer's text.
            tui.ctrl('l').paste("first.jar\nsecond.jar");
            assertThat(tui.await("answer", s -> s.prompt().isPresent() && s.prompt().get().endsWith("first.jar"))
                    .prompt().get())
                    .isEqualTo("add scan (a path, as --sources takes it): first.jar");
            // Ctrl-U clears it.
            tui.ctrl('u');
            assertThat(tui.await("cleared", s -> s.prompt().isPresent() && s.prompt().get().endsWith(": ")).prompt()
                    .get())
                    .isEqualTo("add scan (a path, as --sources takes it): ");
        }
    }

    @Test
    void theTerminalIsAskedForBracketedPastesAndToldToStopOnExit() {
        TuiDriver tui = start();
        tui.settle();
        tui.ctrl('q');
        tui.join();
        assertThat(tui.tui.controlSent).containsExactly(TuiInput.PASTE_ON, TuiInput.PASTE_OFF);
    }

    /** The paste markers, decoded as the process's terminal decodes them: Lanterna's patterns and the TUI's. */
    @Test
    void thePasteMarkersAreDecodedAndWhatIsBetweenThemKeepsItsTabsAndLineBreaks() throws IOException {
        InputDecoder decoder = new InputDecoder(new StringReader("\u001b[200~a\tb\nc\u001b[201~\u001b[200~"));
        decoder.addProfile(new DefaultKeyDecodingProfile());
        decoder.addProfile(TuiInput::patterns);
        List<KeyStroke> keys = new ArrayList<>();
        KeyStroke key;
        while ((key = decoder.getNextCharacter(true)) != null && key.getKeyType() != KeyType.EOF) {
            keys.add(key);
        }
        assertThat(keys.getFirst()).isInstanceOf(TuiInput.PasteStart.class);
        assertThat(keys.get(6)).isInstanceOf(TuiInput.PasteEnd.class);
        assertThat(keys.subList(1, 6).stream().map(TuiInput::pasted).reduce("", String::concat)).isEqualTo("a\tb\nc");
        assertThat(keys.get(7)).isInstanceOf(TuiInput.PasteStart.class);
        // Alt-Backspace (ESC DEL, Option-Delete with Option as Meta) is one key, Backspace with Alt, not Esc then
        // Backspace.
        InputDecoder alt = new InputDecoder(new StringReader("\u001b\u007f"));
        alt.addProfile(new DefaultKeyDecodingProfile());
        alt.addProfile(TuiInput::patterns);
        KeyStroke altBackspace = alt.getNextCharacter(true);
        assertThat(altBackspace.getKeyType()).isEqualTo(KeyType.Backspace);
        assertThat(altBackspace.isAltDown()).isTrue();
        assertThat(Tui.keys(altBackspace)).containsExactly(altBackspace);
        // Without the TUI's patterns, the marker would be Alt-[ and "200~" typed in.
        InputDecoder plain = new InputDecoder(new StringReader("\u001b[200~"));
        plain.addProfile(new DefaultKeyDecodingProfile());
        assertThat(plain.getNextCharacter(true).isAltDown()).isTrue();
    }

    @Test
    void theClipboardUsesTheLocalCommandOnlyInALocalSessionAndAlwaysSendsOsc52() {
        Map<String, String> local = Map.of("DISPLAY", ":0");
        assertThat(TuiClipboard.tool(Map.of(), "Mac OS X", command -> true)).map(TuiClipboard.Tool::name)
                .contains("pbcopy");
        assertThat(TuiClipboard.tool(Map.of("SSH_CONNECTION", "1 2 3 4"), "Mac OS X", command -> true)).isEmpty();
        assertThat(TuiClipboard.tool(Map.of("WAYLAND_DISPLAY", "wayland-0"), "Linux", command -> true))
                .map(TuiClipboard.Tool::name).contains("wl-copy");
        assertThat(TuiClipboard.tool(local, "Linux", command -> command.equals("xsel"))).map(TuiClipboard.Tool::name)
                .contains("xsel");
        assertThat(TuiClipboard.tool(local, "Linux", command -> false)).isEmpty();
        assertThat(TuiClipboard.tool(Map.of(), "Linux", command -> true)).isEmpty();

        List<String> sent = new ArrayList<>();
        TuiClipboard viaTool = new TuiClipboard(sent::add, Optional.of(new TuiClipboard.Tool("cat", List.of("cat"))));
        assertThat(viaTool.copy("a\nb\n")).isEqualTo("copied 2 lines (4 characters): cat, and OSC 52 to the terminal");
        assertThat(sent).containsExactly("\u001b]52;c;" + Base64.getEncoder()
                .encodeToString("a\nb\n".getBytes(StandardCharsets.UTF_8)) + "\u0007");
        assertThat(viaTool.copied()).isEqualTo("a\nb\n");
        TuiClipboard broken = new TuiClipboard(sent::add,
                Optional.of(new TuiClipboard.Tool("false", List.of("false"))));
        assertThat(broken.copy("x")).isEqualTo("copied 1 character: OSC 52 to the terminal (if nothing arrives, the "
                + "terminal doesn't allow OSC 52); false failed: exit 1");
        String huge = "x".repeat(TuiClipboard.OSC52_LIMIT);
        assertThat(new TuiClipboard(sent::add, Optional.empty()).copy(huge))
                .isEqualTo("copied 100000 characters for Ctrl-V here only; too long for OSC 52");
    }

    @Test
    void theBufferUndoesInStepsAndKeepsWhatWasSaved() {
        TuiBuffer buffer = new TuiBuffer();
        buffer.load("ab\r\ncd");
        buffer.end();
        buffer.insert('x');
        buffer.insert('y');
        buffer.insert(' ');
        buffer.insert('z');
        assertThat(buffer.text()).isEqualTo("abxy z\r\ncd");
        // Typed characters join one step until a space.
        buffer.undo();
        assertThat(buffer.text()).isEqualTo("abxy\r\ncd");
        buffer.undo();
        assertThat(buffer.text()).isEqualTo("ab\r\ncd");
        assertThat(buffer.modified()).isFalse();
        buffer.redo();
        buffer.saved();
        buffer.undo();
        assertThat(buffer.modified()).isTrue();
        // A multi-line insert keeps the file's line breaks, and a selection across lines deletes as one.
        buffer.load("ab\r\ncd");
        buffer.end();
        buffer.insert("1\n2\r\n3");
        assertThat(buffer.text()).isEqualTo("ab1\r\n2\r\n3\r\ncd");
        buffer.moveToOffset(1);
        buffer.mark();
        buffer.moveToOffset(9);
        assertThat(buffer.selected()).isEqualTo("b1\r\n2\r\n3");
        buffer.backspace();
        assertThat(buffer.text()).isEqualTo("a\r\ncd");
        buffer.undo();
        assertThat(buffer.text()).isEqualTo("ab1\r\n2\r\n3\r\ncd");
        // An anchor left on the cursor (Shift-Home at a line's start) selects nothing, and Backspace doesn't make it
        // select.
        buffer.load("ab\ncd");
        buffer.moveTo(1, 0);
        buffer.mark();
        buffer.home();
        buffer.backspace();
        assertThat(buffer.text()).isEqualTo("abcd");
        assertThat(buffer.hasSelection()).isFalse();
        buffer.insert('x');
        assertThat(buffer.text()).isEqualTo("abxcd");
        // Typing after a move starts a new undo step: what was there before the selection was replaced comes back.
        buffer.load("");
        buffer.insert('a');
        buffer.insert('b');
        buffer.mark();
        buffer.wordLeft();
        buffer.insert('x');
        assertThat(buffer.text()).isEqualTo("x");
        buffer.undo();
        assertThat(buffer.text()).isEqualTo("ab");
        // Ctrl-U at a line's start deletes nothing.
        buffer.load("ab\ncd");
        buffer.moveTo(1, 0);
        buffer.deleteToLineStart();
        assertThat(buffer.text()).isEqualTo("ab\ncd");
    }
}
