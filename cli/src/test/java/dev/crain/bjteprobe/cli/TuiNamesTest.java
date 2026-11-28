package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.googlecode.lanterna.TerminalSize;
import com.googlecode.lanterna.input.KeyType;
import dev.crain.bjteprobe.query.schema.EntityType;
import dev.crain.bjteprobe.query.schema.FunctionDef;
import dev.crain.bjteprobe.query.schema.RelationDef;
import dev.crain.bjteprobe.query.schema.Schema;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * What the installed domains export, in the TUI (docs/cli.md, "Names and completion"): the names browser (F6),
 * completion after {@code x.}, and Ctrl-O on a def (in the defs pane, or under the cursor) showing its text, from an
 * imported file too. The names are read from {@link Schema#installed()}; the only names written here are the examples
 * checked.
 */
class TuiNamesTest {
    @TempDir
    Path dir;

    private final TuiNames names = new TuiNames(Schema.installed());

    private TuiDriver start(String... args) {
        // The names are built at start off the UI thread; here, before the keys arrive.
        return TuiDriver.start(new TerminalSize(100, 30), Tui::names, dir, args);
    }

    @Test
    void everyRelationFunctionTypeAndAttributeTheSchemaHasIsListed() {
        Schema schema = Schema.installed();
        for (Schema.Name name : schema.names()) {
            if (name.def() instanceof RelationDef<?> relation) {
                assertThat(names.entries()).as(name.name()).anySatisfy(entry -> assertThat(entry.line())
                        .isEqualTo(String.format("%-10s %s", "relation", name.name() + ": " + relation.type().name())
                        + "  · " + name.where()));
            } else if (name.def() instanceof FunctionDef function) {
                assertThat(names.entries()).as(name.name())
                        .anySatisfy(entry -> assertThat(entry.shown()).isEqualTo(function.signature()));
            }
        }
        for (var type : schema.types()) {
            if (type instanceof EntityType<?> entity) {
                for (var attribute : entity.attributes()) {
                    assertThat(names.entries()).as(entity.name() + "." + attribute.name())
                            .anySatisfy(entry -> assertThat(entry.shown())
                            .isEqualTo(entity.name() + "." + attribute.name() + ": " + attribute.type().name()));
                }
            }
        }
        // The user's example: the spring domain's bean has declaredBy.
        assertThat(names.matching("bean.declared")).extracting(TuiNames.Entry::line)
                .anySatisfy(line -> assertThat(line).startsWith("attribute  Bean.declaredBy: Type  · spring"));
        assertThat(names.matching("declaredby bean")).isNotEmpty();
    }

    @Test
    void completionOffersTheMembersOfTheTypeBeforeTheDot() {
        String bean = "with domain spring {\nfrom bean b where b.";
        TuiNames.Offer offer = names.offer(bean, bean.length()).orElseThrow();
        assertThat(offer.type().name()).isEqualTo("Bean");
        assertThat(offer.members()).extracting(TuiNames.Member::name).contains("name", "class", "declaredBy");
        assertThat(offer.members()).extracting(TuiNames.Member::name)
                .isEqualTo(TuiNames.members(offer.type()).stream().map(TuiNames.Member::name).toList());
        // A prefix narrows it; a dotted name follows the attributes.
        String prefix = bean + "decl";
        assertThat(names.offer(prefix, prefix.length()).orElseThrow().members()).extracting(TuiNames.Member::name)
                .containsExactly("declaredBy");
        String chained = bean + "declaredBy.";
        assertThat(names.offer(chained, chained.length()).orElseThrow().type().name()).isEqualTo("Type");
        // A navigation binds its element's type; a def that selects one variable, that variable's.
        String call = "from method m, m.calls c where c.";
        assertThat(names.offer(call, call.length()).orElseThrow().type())
                .isEqualTo(Schema.installed().type("Method").map(type -> ((EntityType<?>) type)
                .many("calls").orElseThrow().element()).orElseThrow());
        String def = "with domain spring {\ndef controllers() = from bean b where b.class has @RestController select "
                + "b\n\nfrom controllers() c select c.";
        assertThat(names.offer(def, def.length()).orElseThrow().type().name()).isEqualTo("Bean");
        // Nothing in a string, after a number, or for an unknown name.
        for (String text : List.of("from bean b where b.name == \"b.", "from bean b where 1.", "from bean b where x.",
                "from bean b // b.")) {
            assertThat(names.offer(text, text.length())).as(text).isEmpty();
        }
    }

    @Test
    void typingADotOffersTheMembersAndTabInsertsTheChosenOne() {
        try (TuiDriver tui = start()) {
            tui.type("with domain spring {\nfrom bean b select b.");
            Tui.Snapshot offered = tui.await("offered", s -> !s.completions().isEmpty());
            assertThat(offered.completions()).contains("declaredBy");
            assertThat(tui.screen()).contains("declaredBy: Type");
            tui.type("decl");
            assertThat(tui.await("narrowed", s -> s.completions().equals(List.of("declaredBy"))).buffer())
                    .endsWith("b.decl");
            tui.key(KeyType.Tab);
            Tui.Snapshot done = tui.await("inserted", s -> s.completions().isEmpty() && s.buffer()
                    .endsWith("b.declaredBy"));
            assertThat(done.focus()).isEqualTo(Tui.Pane.EDITOR);
            assertThat(done.message()).isEqualTo("declaredBy: Type");
            // Esc closes it without cancelling anything; a key that isn't a name's goes on to the editor.
            tui.type(", b.");
            tui.await("offered again", s -> !s.completions().isEmpty());
            tui.key(KeyType.Escape);
            assertThat(tui.await("closed", s -> s.completions().isEmpty()).message()).isEqualTo("declaredBy: Type");
            tui.ctrl(' ');
            tui.await("asked", s -> !s.completions().isEmpty());
            tui.type(" ");
            assertThat(tui.await("typed on", s -> s.completions().isEmpty()).buffer()).endsWith("b. ");
        }
    }

    @Test
    void theNamesBrowserFiltersAsYouTypeAndInsertsTheChosenName() {
        try (TuiDriver tui = start()) {
            tui.key(KeyType.F6);
            Tui.Snapshot all = tui.await("browser", s -> s.overlay().isPresent());
            assertThat(all.overlayLines()).hasSize(names.entries().size());
            tui.type("bean declaredby");
            Tui.Snapshot found = tui.await("filtered", s -> s.overlay()
                    .equals(java.util.Optional.of("names: bean declaredby")));
            assertThat(found.overlayLines()).first().asString().startsWith("attribute  Bean.declaredBy: Type");
            assertThat(tui.screen()).contains("attribute  Bean.declaredBy: Type");
            tui.key(KeyType.Enter);
            Tui.Snapshot inserted = tui.await("inserted", s -> s.overlay().isEmpty());
            assertThat(inserted.buffer()).isEqualTo("declaredBy");
            assertThat(inserted.message()).isEqualTo("inserted declaredBy (attribute)");
            // Ctrl-F opens it too; Esc closes it and changes nothing.
            tui.ctrl('f').type("zzz-nothing");
            assertThat(tui.await("nothing", s -> s.overlay().isPresent() && s.overlayLines().isEmpty()).buffer())
                    .isEqualTo("declaredBy");
            assertThat(tui.screen()).contains("nothing matches");
            tui.key(KeyType.Escape);
            assertThat(tui.await("closed", s -> s.overlay().isEmpty()).buffer()).isEqualTo("declaredBy");
        }
    }

    @Test
    void ctrlOAndEnterInTheDefsPaneShowADefsTextFromAnImportedFileToo() {
        Cli.write(dir.resolve("lib/shared.query"),
                "// The beans with this name.\nwith domain spring {\ndef named(n: String) = from bean b where b.name "
                + "== n select b\n}\n");
        Cli.write(dir.resolve("q.query"), """
                import def named from "shared.query"
                with domain spring {
                def controllers() =
                    from bean b where b.class has @RestController select b

                from named("greetingController") b select b.name
                }
                """);
        try (TuiDriver tui = start("--query-file", "q.query", "--path", "lib")) {
            tui.await("defs", s -> s.defs().size() == 2);
            // Tab to the defs pane: the imported def first.
            tui.times(3, KeyType.Tab).ctrl('o');
            Tui.Snapshot imported = tui.await("imported def", s -> s.overlay().isPresent());
            assertThat(imported.overlay().orElseThrow()).isEqualTo("def named(n: String) · lib/shared.query:3");
            assertThat(imported.overlayLines())
                    .containsExactly("def named(n: String) = from bean b where b.name == n select b");
            // Ctrl-B still cancels a run while a view is open; the view stays.
            tui.ctrl('b');
            assertThat(tui.await("cancel", s -> s.message().equals("nothing is running to cancel")).overlay())
                    .isPresent();
            tui.key(KeyType.Escape);
            // The buffer's own, with Enter: and Enter in the view goes to it.
            tui.key(KeyType.ArrowDown).key(KeyType.Enter);
            Tui.Snapshot own = tui.await("own def", s -> s.overlay().isPresent());
            assertThat(own.overlay().orElseThrow()).isEqualTo("def controllers() · q.query:3");
            assertThat(own.overlayLines()).containsExactly("def controllers() =",
                    "    from bean b where b.class has @RestController select b");
            assertThat(tui.screen()).contains("Enter goes to it in the editor");
            tui.key(KeyType.Enter);
            Tui.Snapshot there = tui.await("went", s -> s.overlay().isEmpty());
            assertThat(there.focus()).isEqualTo(Tui.Pane.EDITOR);
            assertThat(there.row()).isEqualTo(2);
            // In the editor, Ctrl-O on a def's name shows it; on another name, the browser finds it.
            tui.times(3, KeyType.ArrowDown).key(KeyType.Home).times(7, KeyType.ArrowRight).ctrl('o');
            assertThat(tui.await("named", s -> s.overlay().isPresent()).overlay().orElseThrow())
                    .startsWith("def named(n: String)");
            tui.key(KeyType.Escape).key(KeyType.ArrowUp).key(KeyType.ArrowUp).key(KeyType.End)
                    .times(1, KeyType.ArrowLeft).ctrl('o');
            Tui.Snapshot browsed = tui.await("browsed", s -> s.overlay().isPresent());
            assertThat(browsed.overlay()).contains("names: b");
        }
    }

    @Test
    void theCommentAboveADefIsPartOfItsText() {
        var parsed = dev.crain.bjteprobe.query.text.Parser.parse(new dev.crain.bjteprobe.query.syntax.SourceText("t",
                "// first\n// second\ndef a() = from bean b select b\n\ndef c() = from bean b select b\n"));
        List<TuiDefs.Def> defs = TuiDefs.of(parsed, new QueryLibrary(dir, List.of()), dir);
        assertThat(defs).extracting(each -> each.text().orElseThrow())
                .containsExactly("// first\n// second\ndef a() = from bean b select b",
                "def c() = from bean b select b");
        // A file with CRLF line breaks: the text has plain line breaks, no carriage returns to show.
        var crlf = dev.crain.bjteprobe.query.text.Parser.parse(new dev.crain.bjteprobe.query.syntax.SourceText("t",
                "// doc\r\ndef a() =\r\n    from bean b select b\r\n"));
        assertThat(TuiDefs.of(crlf, new QueryLibrary(dir, List.of()), dir).getFirst().text())
                .contains("// doc\ndef a() =\n    from bean b select b");
    }
}
