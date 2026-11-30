package dev.crain.bjteprobe.query;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import dev.crain.bjteprobe.core.Completeness;
import dev.crain.bjteprobe.core.Fact;
import dev.crain.bjteprobe.core.Scan;
import dev.crain.bjteprobe.core.Tri;
import dev.crain.bjteprobe.query.eval.Plan;
import dev.crain.bjteprobe.query.eval.Result;
import dev.crain.bjteprobe.query.schema.Prim;
import dev.crain.bjteprobe.testkit.Golden;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class EvaluatorTest {
    private final Scan scan = TestSchema.scan();

    private Result run(String text) {
        return Queries.run("t", text, scan).results().getLast();
    }

    /** {@code text} where the routes and their covers functions are in scope. */
    private Result routes(String text) {
        return run("with domain sample.routes {\n" + text + "\n}");
    }

    @Test
    void semanticsMatchTheGolden() {
        Queries.Ran ran = Queries.run("semantics.query", ParserTest.resource("eval/semantics.query"), scan);
        assertThat(ran.warnings()).isEmpty();
        Golden.assertMatches("eval/semantics.txt", ran.results().stream().map(Result::render).collect(Collectors.joining("\n")));
    }

    /** A value the engine can't determine is no value at all: UNKNOWN in every column type, unlike the string "UNKNOWN". */
    @Test
    void anUndeterminedValuePrintsAsUnknownInEveryColumnType() {
        Fact<List<Object>> row = Fact.<List<Object>>of(Arrays.asList(null, null, null, null, "UNKNOWN")).withTruth(Tri.UNKNOWN);
        Result.Table table = new Result.Table("q", List.of("s", "i", "b", "e", "t"),
                List.of(Prim.STRING, Prim.INT, Prim.BOOL, TestSchema.Item.TYPE, Prim.STRING), List.of(row),
                Completeness.COMPLETE, List.of(), Map.of());
        assertThat(table.render()).isEqualTo("""
                q
                -- 1 row, complete: s | i | b | e | t
                UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | "UNKNOWN"  [UNKNOWN]
                """);
    }

    /**
     * A key whose type has a partial order lists rows in its total order, and labels UNKNOWN the rows tied on the keys
     * before it whose order it leaves undetermined: tasks of rank 2 in groups x and y, but not those of rank 3, all in z.
     */
    @Test
    void rowsAPartialOrderLeavesUndeterminedAreUnknown() {
        Result.Table table = (Result.Table) run("from task t select t.name, t.slot orderedBy t.rank, t.slot");
        assertThat(table.rows()).extracting(row -> row.value().getFirst() + " " + row.truth())
                .containsExactly("a TRUE", "c UNKNOWN", "d UNKNOWN", "b UNKNOWN", "f TRUE", "e TRUE");
        assertThat(table.rows().get(1).evidence()).extracting(evidence -> evidence.render())
                .containsExactly("x#1 and y#1 are in different groups, whose order isn't known @ -");
        assertThat(table.rows().get(3).evidence()).hasSize(2);
        // Ordered by the slot alone, every row is tied with every other: only rows in one group, with no other, are known.
        Result.Table bySlot = (Result.Table) run("from task t where t.rank == 3 select t.name orderedBy t.slot");
        assertThat(bySlot.rows()).extracting(row -> row.value().getFirst() + " " + row.truth()).containsExactly("f TRUE", "e TRUE");
        assertThat(((Result.Table) run("from task t select t.name orderedBy t.slot")).rows()).extracting(Fact::truth)
                .containsOnly(Tri.UNKNOWN);
    }

    /**
     * {@code <} and {@code >} on a type with a partial order follow it: TRUE or FALSE where it decides, UNKNOWN, saying
     * why, where it leaves the two undetermined. Slots of one group are ordered by position; slots of different groups
     * aren't.
     */
    @Test
    void lessThanFollowsAPartialOrder() {
        Result.Table table = (Result.Table) run("""
                from task a, task b
                where a.name == "c" and (b.name == "d" or b.name == "c" or b.name == "b")
                select b.name, a.slot < b.slot, a.slot > b.slot
                """);
        assertThat(table.rows()).extracting(row -> row.value().stream().map(String::valueOf).collect(Collectors.joining(" ")))
                .containsExactly("b UNKNOWN UNKNOWN", "c FALSE FALSE", "d TRUE FALSE");
        // a > b is b < a, so the second column's reason names them the other way round.
        assertThat(table.rows().getFirst().evidence()).extracting(evidence -> evidence.render()).containsExactly(
                "x#1 and y#1 are in different groups, whose order isn't known @ -", "y#1 and x#1 are in different groups, whose order isn't known @ -");
        // In a where clause, an undetermined comparison keeps the row as UNKNOWN.
        Result.Table where = (Result.Table) run("from task a, task b where a.name == \"c\" and a.slot < b.slot select b.name");
        assertThat(where.rows()).extracting(row -> row.value().getFirst() + " " + row.truth())
                .containsExactly("a TRUE", "b UNKNOWN", "d TRUE", "e UNKNOWN", "f UNKNOWN");
    }

    @Test
    void existsIsFalseOnlyWhenNothingCouldBeMissing() {
        assertThat(((Result.Truth) run("exists item i where i.name == \"zzz\"")).answer().value()).isEqualTo(Tri.FALSE);
        Result.Truth partial = (Result.Truth) run("exists klass k where k.name == \"zzz\"");
        assertThat(partial.answer().value()).isEqualTo(Tri.UNKNOWN);
        assertThat(partial.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(((Result.Truth) run("exists item i where i.name == \"c\"")).answer().value()).isEqualTo(Tri.UNKNOWN);
        assertThat(((Result.Truth) run("exists item i where i.name == \"gone\"")).answer().value()).isEqualTo(Tri.FALSE);
    }

    /** What decides an {@code exists} is what it read, not what the statement read before it. */
    @Test
    void existsIsDecidedByTheRelationsItReads() {
        Result.Table table = (Result.Table) run("""
                def none() = exists item i where i.name == "zzz"
                def partly() = exists klass k where k.name == "zzz"
                from klass k select k.name, none(), partly()
                """);
        assertThat(table.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(table.rows()).isNotEmpty().allSatisfy(row -> {
            assertThat(row.value().get(1)).isEqualTo(Tri.FALSE);
            assertThat(row.value().get(2)).isEqualTo(Tri.UNKNOWN);
        });
        // Read through a definition the exists calls, a partial relation still leaves "no rows" undecided.
        Result.Table nested = (Result.Table) run("""
                def klassNamed(n: String) = from klass k where k.name == n select k
                def throughDef() = exists klassNamed("zzz") k
                from item i where i.name == "a" select throughDef()
                """);
        assertThat(nested.rows()).singleElement().satisfies(row -> assertThat(row.value().getFirst()).isEqualTo(Tri.UNKNOWN));
    }

    /**
     * A partitioned relation keeps its completeness per partition: a read restricted to one, by a where conjunct on its
     * key, is as complete as that partition, so exists is decided there while another partition is partial.
     */
    @Test
    void aReadRestrictedToOnePartitionIsAsCompleteAsIt() {
        Result.Truth a = (Result.Truth) run("exists piece p where p.group == \"a\" and p.name == \"zzz\"");
        assertThat(a.answer().value()).isEqualTo(Tri.FALSE);
        assertThat(a.completeness()).isEqualTo(Completeness.COMPLETE);
        Result.Truth b = (Result.Truth) run("exists piece p where p.group == \"b\" and p.name == \"zzz\"");
        assertThat(b.answer().value()).isEqualTo(Tri.UNKNOWN);
        assertThat(b.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(((Result.Truth) run("exists piece p where p.name == \"zzz\"")).answer().value()).as("unrestricted").isEqualTo(Tri.UNKNOWN);
        assertThat(((Result.Truth) run("exists piece p where p.group != \"b\" and p.name == \"zzz\"")).answer().value()).as("not equality")
                .isEqualTo(Tri.UNKNOWN);
        assertThat(((Result.Truth) run("exists piece p where p.group == \"a\" or p.name == \"zzz\"")).answer().value()).as("not a conjunct")
                .isEqualTo(Tri.TRUE);

        // Joined to an outer row through a definition's parameter: each row's answer is decided by its own group.
        Result.Table joined = (Result.Table) run("""
                def lacksFour(g: String) = exists piece p where p.group == g and p.name == "four"
                from piece q select q.name, lacksFour(q.group)
                """);
        assertThat(joined.rows()).extracting(row -> row.value().get(0) + " " + row.value().get(1)).containsExactly("one FALSE", "two FALSE",
                "three UNKNOWN");
        assertThat(joined.completeness()).as("the outer read is of every group").isEqualTo(Completeness.PARTIAL);
        // And within one query, by a binding before it.
        Result.Table within = (Result.Table) run("from piece q where q.group == \"a\" select q.name");
        assertThat(within.completeness()).isEqualTo(Completeness.COMPLETE);
    }

    /**
     * A partition partial in only some values of the scope attribute ({@code RelationDef.scopedBy}): a read of it
     * narrowed to the values it has all of is complete. The narrowing may be an {@code or} of {@code and}s: each
     * alternative must keep only rows the partition has all of, a head, or values it has all of. Two strategies' marks
     * meet: b is complete only in what both say.
     */
    @Test
    void aPartitionPartialInSomeKindsIsCompleteInTheOthers() {
        assertThat(truth("exists tile t where t.group == \"b\" and t.kind == \"edge\" and t.name == \"zzz\"")).isEqualTo("FALSE, complete");
        assertThat(truth("exists tile t where t.group == \"b\" and t.kind == \"fill\" and t.name == \"zzz\"")).as("one mark says fills may be missing")
                .isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists tile t where t.group == \"b\" and t.name == \"zzz\"")).as("any kind").isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists tile t where t.group == \"c\" and t.kind == \"edge\" and t.name == \"zzz\"")).as("partial in every kind")
                .isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists tile t where t.group == \"b\" and (t.kind == \"edge\" and t.name == \"zzz\" or t.kind == \"head\" and t.name == \"yyy\")"))
                .as("an edge, or a head").isEqualTo("FALSE, complete");
        assertThat(truth("exists tile t where t.group == \"b\" and (t.kind == \"edge\" and t.name == \"zzz\" or t.name == \"yyy\")"))
                .as("an edge, or anything").isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists tile t where t.kind == \"edge\" and t.name == \"zzz\"")).as("every group: c may miss edges").isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists tile t where (t.group == \"a\" or t.group == \"b\") and t.kind == \"edge\" and t.name == \"zzz\""))
                .as("no key, and the group isn't shared: c counts").isEqualTo("UNKNOWN, partial");
        // Per group, through a definition's parameter: the key is known before the binding.
        Result.Table joined = (Result.Table) run("""
                def edgeNamed(g: String, n: String) = exists tile t where t.group == g and t.kind == "edge" and t.name == n
                from tile h where h.kind == "head" select h.group, edgeNamed(h.group, "zzz")
                """);
        assertThat(joined.rows()).extracting(row -> row.value().get(0) + " " + row.value().get(1)).containsExactly("a FALSE", "b FALSE",
                "c UNKNOWN");
        assertThat(((Result.Table) run("from tile t where t.kind == \"head\" select t.group")).completeness()).isEqualTo(Completeness.COMPLETE);
    }

    /**
     * A read narrowed to values of an attribute every row of a partition shares is as complete as the partitions with
     * those values; a read of the heads, as complete as the relation's strategies.
     */
    @Test
    void aReadNarrowedToSomePartitionsIsAsCompleteAsThey() {
        assertThat(truth("exists part p where p.colour == \"red\" and p.name == \"zzz\"")).isEqualTo("FALSE, complete");
        assertThat(truth("exists part p where p.colour == \"blue\" and p.name == \"zzz\"")).isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists part p where (p.colour == \"red\" or p.colour == \"green\") and p.name == \"zzz\"")).isEqualTo("FALSE, complete");
        assertThat(truth("exists part p where (p.colour == \"red\" or p.colour == \"blue\") and p.name == \"zzz\"")).isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists part p where p.name == \"zzz\"")).as("unrestricted").isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists part p where p.colour != \"blue\" and p.name == \"zzz\"")).as("not equality").isEqualTo("UNKNOWN, partial");
        assertThat(truth("exists part p where (p.colour == \"red\" or p.name == \"x\") and p.name == \"zzz\"")).as("an or of two attributes")
                .isEqualTo("UNKNOWN, partial");
        // The heads: b's is there, however partial b is.
        assertThat(truth("exists part p where p.role == \"head\" and p.name == \"zzz\"")).isEqualTo("FALSE, complete");
        assertThat(truth("exists part p where (p.role == \"head\" or p.role == \"member\") and p.name == \"zzz\"")).isEqualTo("UNKNOWN, partial");
        assertThat(((Result.Table) run("from part p where p.role == \"head\" select p.group")).completeness()).isEqualTo(Completeness.COMPLETE);
        // A value known before the binding: a definition's parameter, per row.
        Result.Table joined = (Result.Table) run("""
                def lacks(c: String) = exists part p where p.colour == c and p.name == "zzz"
                from part q where q.role == "head" select q.colour, lacks(q.colour)
                """);
        assertThat(joined.rows()).extracting(row -> row.value().get(0) + " " + row.value().get(1)).containsExactly("red FALSE", "blue UNKNOWN",
                "green FALSE");
        assertThat(joined.completeness()).as("the inner reads of b").isEqualTo(Completeness.PARTIAL);
    }

    /**
     * A statement shows only the problems of the grammars it reads. A diagnostic about one partition shows where a read
     * may keep that partition's rows by the attributes the partitions share (here a part's colour, as a trace step's
     * grammar), and one about the relation everywhere. Where that can't be told (no filter on a shared attribute, a value
     * that can't be determined), every diagnostic shows. The rows and truths are the same as without the filtering.
     */
    @Test
    void aReadShowsOnlyTheProblemsOfThePartitionsItMayKeep() {
        String lost = "WARNING PARTS_LOST: group b may be missing parts";
        String note = "INFO PARTS_NOTE: every group's parts";
        String odd = "WARNING PARTS_ODD: group c is odd";
        // Narrowed to red: b's warning doesn't show; the note, about the relation, does.
        Result.Table red = (Result.Table) run("from part p where p.colour == \"red\" select p.name");
        assertThat(red.rows()).extracting(row -> row.value().getFirst()).containsExactly("a0", "one");
        assertThat(problems(red)).containsExactly(note, odd);
        // Narrowed to blue, or red or blue, b's shows.
        assertThat(problems(run("from part p where p.colour == \"blue\" select p.name"))).containsExactly(lost, note, odd);
        assertThat(problems(run("from part p where (p.colour == \"red\" or p.colour == \"blue\") and p.name != \"x\" select p.name")))
                .containsExactly(lost, note, odd);
        // No filter on the colour: every partition may be read.
        assertThat(problems(run("from part p select p.name"))).containsExactly(lost, note, odd);
        assertThat(problems(run("from part p where p.role == \"head\" select p.name"))).as("the head isn't a shared attribute")
                .containsExactly(lost, note, odd);
        assertThat(problems(run("from part p where p.group == \"a\" select p.name"))).as("the key narrows nothing here")
                .containsExactly(lost, note, odd);
        // An alternative with no colour allows any partition.
        assertThat(problems(run("from part p where p.colour == \"red\" or p.name == \"two\" select p.name"))).containsExactly(lost, note, odd);
        // A value known before the binding, per row: the reads of b (blue) show its warning, a's (red) don't.
        assertThat(problems(run("""
                def lacks(c: String) = exists part p where p.colour == c and p.name == "zzz"
                from part q where q.role == "head" and q.colour == "red" select q.colour, lacks(q.colour)
                """))).containsExactly(note, odd);
        assertThat(problems(run("""
                def lacks(c: String) = exists part p where p.colour == c and p.name == "zzz"
                from part q where q.role == "head" and q.colour == "red" select q.colour, lacks("blue")
                """))).containsExactly(lost, note, odd);
        // The same answers as without the filter.
        assertThat(truth("exists part p where p.colour == \"red\" and p.name == \"zzz\"")).isEqualTo("FALSE, complete");
        assertThat(truth("exists part p where p.colour == \"blue\" and p.name == \"zzz\"")).isEqualTo("UNKNOWN, partial");
        // c's warning, given about c and about the relation, is about the relation: one copy, at the worst severity.
        assertThat(problems(run("from part p where p.colour == \"blue\" select p.name"))).filteredOn(line -> line.contains("odd")).containsExactly(odd);
    }

    /**
     * A statement shows the problems of the partitions its functions declare they read ({@code blueParts} reads the blue
     * groups), as if it read them itself; through definitions too, and with no read of the relation of its own. Its rows
     * and completeness don't move.
     */
    @Test
    void aStatementShowsTheProblemsOfThePartitionsItsFunctionsRead() {
        String lost = "WARNING PARTS_LOST: group b may be missing parts";
        String note = "INFO PARTS_NOTE: every group's parts";
        String odd = "WARNING PARTS_ODD: group c is odd";
        Result.Table red = (Result.Table) run("from part p, item i where p.colour == \"red\" and i.name == \"a\" select p.name, blueParts(i)");
        assertThat(problems(red)).containsExactly(lost, note, odd);
        assertThat(red.rows()).extracting(row -> row.value().getFirst() + " " + row.value().get(1) + " " + row.truth())
                .containsExactly("a0 TRUE TRUE", "one TRUE TRUE");
        assertThat(red.completeness()).as("what the statement read itself: red").isEqualTo(Completeness.COMPLETE);
        // Without the function: only the red groups' problems and the relation's.
        assertThat(problems(run("from part p, item i where p.colour == \"red\" and i.name == \"a\" select p.name"))).containsExactly(note, odd);
        // With no read of part: the declared partitions' problems and the relation's (none without the function).
        assertThat(problems(run("from item i where i.name == \"a\" select blueParts(i)"))).containsExactly(lost, note, odd);
        assertThat(problems(run("from item i where i.name == \"a\" select i.name"))).isEmpty();
        // Through a definition, called or not by the time a row reaches it: the plan names it.
        assertThat(problems(run("""
                def anyBlue() = exists item i where blueParts(i)
                from item j where j.name == "a" and anyBlue() select j.name
                """))).filteredOn(line -> line.contains("PARTS")).containsExactly(lost, note, odd);
        assertThat(problems(run("""
                def anyBlue() = exists item i where blueParts(i)
                from item j where j.name == "nothing" and anyBlue() select j.name
                """))).as("no row reached the call").filteredOn(line -> line.contains("PARTS")).containsExactly(lost, note, odd);
    }

    /** In the test build, a function that reads partitions it doesn't declare fails, naming the read. */
    @Test
    void aReadThatIsNotDeclaredFailsTheTests() {
        assertThat(dev.crain.bjteprobe.query.schema.ReadCheck.ON).as("the test build sets bjteprobe.checkReads").isTrue();
        assertThatThrownBy(() -> run("from item i select undeclaredParts(i)")).isInstanceOf(AssertionError.class)
                .hasMessageContaining("Function undeclaredParts reads part.colour == (every value) without declaring it");
        assertThatThrownBy(() -> run("from item i select greenParts(i)")).isInstanceOf(AssertionError.class)
                .hasMessageContaining("Function greenParts reads part.colour == \"green\" without declaring it")
                .hasMessageContaining("it declares [part.colour in [blue]]");
        // Declared, it passes.
        assertThat(run("from item i select blueParts(i)").diagnostics()).isNotEmpty();
        // Memoised (ReadMemo), its narrowed read replays as narrowed: no read of every partition on a later call.
        String twice = "from item i, item j where i.name == j.name select memoBlueParts(i), memoBlueParts(j)";
        assertThat(run(twice).diagnostics()).isNotEmpty();
        assertThat(run(twice).diagnostics()).isNotEmpty();
    }

    private static List<String> problems(Result result) {
        return result.diagnostics().stream().map(diagnostic -> diagnostic.severity() + " " + diagnostic.code() + ": " + diagnostic.message()).toList();
    }

    /**
     * An exists inside another answers for what it read. The outer one reads its answer, so a nested TRUE that read a
     * partial partition on the way, or a nested UNKNOWN, decides only as far as it is decided.
     */
    @Test
    void aNestedExistsAnswersForItsOwnReads() {
        // anyB is TRUE (b has a part), having read b, which is partial: the outer exists is FALSE, decided, not UNKNOWN.
        Result.Truth outer = (Result.Truth) run("""
                def anyB() = exists part p where p.group == "b" and p.name == "two"
                exists part q where q.group == "a" and not anyB()
                """);
        assertThat(outer.answer().value()).isEqualTo(Tri.FALSE);
        assertThat(outer.completeness()).as("the statement read b").isEqualTo(Completeness.PARTIAL);
        // A nested UNKNOWN keeps its row UNKNOWN.
        assertThat(((Result.Truth) run("""
                def noneInB() = exists part p where p.group == "b" and p.name == "zzz"
                exists part q where q.group == "a" and not noneInB()
                """)).answer().value()).isEqualTo(Tri.UNKNOWN);
        // A definition's rows read as a source still count: the outer exists reads b's rows through it.
        assertThat(truth("""
                def inB() = from part p where p.group == "b" select p
                exists inB() p where p.name == "zzz"
                """)).isEqualTo("UNKNOWN, partial");
    }

    /** exists(x) for whether a value exists, and size(list). */
    @Test
    void existsAndSizeTellValuesApart() {
        Result.Table table = (Result.Table) run("""
                from item i
                select i.name, exists(half(i)), exists(!half(i)), size(letters(i)), size(letters(i)) == 0, exists(letters(i)[5])
                """);
        assertThat(table.rows()).extracting(row -> row.value().stream().map(String::valueOf).collect(Collectors.joining(" ")) + " " + row.truth())
                .containsExactly("a FALSE UNKNOWN 1 FALSE FALSE UNKNOWN", "b TRUE TRUE 1 FALSE FALSE TRUE", "c UNKNOWN UNKNOWN null UNKNOWN UNKNOWN UNKNOWN");
        // (a's row is UNKNOWN as !half(i) is, as str(!half(i)) would make it; c's list is undetermined, so are its size and elements.)
        assertThatThrownBy(() -> run("from item i select size(i.name)")).hasMessageContaining("TYPE_MISMATCH")
                .hasMessageContaining("Argument list of size must be a list, not a String");
        assertThatThrownBy(() -> run("from item i select exists(i.name, i.name)")).hasMessageContaining("ARGUMENT_COUNT");
        assertThat(Queries.parse("from item i where exists(half(i)) select size(letters(i))"))
                .isEqualTo(Queries.parse(dev.crain.bjteprobe.query.text.Printer.print(Queries.parse(
                        "from item i where exists(half(i)) select size(letters(i))"))));
    }

    /**
     * An assumption configuration, declared once and switched on by {@code with}, is assumed by every statement in the
     * block; the statement's own {@code assuming} overrides one with the same key; nested blocks add.
     */
    @Test
    void anAssumptionConfigurationHoldsForItsBlock() {
        Queries.Ran ran = Queries.run("t", """
                assumptions shut = closed()
                from item i where i.name == "b" select big(i)
                with assumptions shut {
                    from item i where i.name == "b" select big(i)
                    with maxDepth 3 {
                        from item i where i.name == "b" select big(i)
                    }
                }
                with assumptions [shut] {
                    from item i where i.name == "b" select big(i) assuming tags("x")
                }
                """, scan);
        assertThat(ran.results()).extracting(result -> ((Result.Table) result).rows().getFirst())
                .extracting(row -> row.value().getFirst() + " " + row.assumptions().stream().map(a -> a.render()).toList())
                .containsExactly("UNKNOWN []", "FALSE [closed]", "FALSE [closed]", "FALSE [closed]");
        // The statement's text is its own; the block's assumptions are the plan's.
        assertThat(ran.results().get(1).render()).startsWith("from item i\nwhere i.name == \"b\"\nselect big(i)\n");
        // The header names the configurations in force, and what each holds, so the second result's header names `shut`.
        // Rows keep their own labels.
        assertThat(ran.results()).extracting(result -> result.render().lines().filter(line -> line.startsWith("--")).findFirst().orElseThrow())
                .containsExactly("-- 1 row, complete: big(i)",
                        "-- 1 row, complete, assumptions shut = closed: big(i)",
                        "-- 1 row, complete, assumptions shut = closed: big(i)",
                        "-- 1 row, complete, assumptions shut = closed: big(i)");
        assertThat(ran.results().get(1).configurations()).extracting(Plan.Configured::name).containsExactly("shut");
        // Several: each with what of it holds, `; ` between; a configuration wholly replaced by a nearer one is left out.
        Queries.Ran several = Queries.run("t", """
                assumptions shut = closed()
                assumptions a = tags("a")
                assumptions b = tags("b")
                with assumptions [shut, a] {
                    exists item i where i.name == "b"
                    with assumptions b {
                        exists item i where i.name == "b"
                    }
                    exists item i where i.name == "b" assuming tags("own")
                }
                """, scan);
        assertThat(several.results()).extracting(result -> result.render().lines().filter(line -> line.startsWith("--")).findFirst().orElseThrow())
                .containsExactly("-- TRUE, complete, assumptions shut = closed; assumptions a = tags[a]",
                        "-- TRUE, complete, assumptions shut = closed; assumptions b = tags[b]",
                        "-- TRUE, complete, assumptions shut = closed");
        // A configuration names no statement: it is a declaration, with nothing to run.
        assertThat(Queries.run("t", "assumptions shut = closed()", scan).results()).isEmpty();
        // Printed as declared, and read back to the same tree.
        String text = "assumptions shut = closed(), tags(\"a\", \"b\")\n\nwith assumptions shut {\n    exists item i\n}\n";
        assertThat(dev.crain.bjteprobe.query.text.Printer.print(Queries.parse(text))).isEqualTo(text);
    }

    private String truth(String text) {
        Result.Truth truth = (Result.Truth) run(text);
        return truth.answer().value() + ", " + truth.completeness().name().toLowerCase(java.util.Locale.ROOT);
    }

    /**
     * A join through a keyed function compares only within matching buckets, and ANY: the same rows, labels,
     * completeness and diagnostics as without keys, in the same order, with fewer calls.
     */
    @Test
    void aKeyedJoinComparesWithinBuckets() {
        for (String where : List.of("%s(p.text, q.text)", "%s(p.text, q.text) and p.text != q.text", "p.text != \"/c\" and %s(p.text, q.text)",
                "%s(q.text, p.text)")) {
            TestSchema.COVERS_CALLS.set(0);
            TestSchema.COVERS_ALL_CALLS.set(0);
            Result.Table keyed = (Result.Table) routes("from route p, route q where " + where.formatted("covers") + " select p.text, q.text");
            Result.Table all = (Result.Table) routes("from route p, route q where " + where.formatted("coversAll") + " select p.text, q.text");
            assertThat(keyed.rows()).as(where).isEqualTo(all.rows()).isNotEmpty();
            assertThat(keyed.completeness()).isEqualTo(all.completeness());
            assertThat(keyed.diagnostics()).isEqualTo(all.diagnostics());
            assertThat(TestSchema.COVERS_ALL_CALLS.get()).as(where).isGreaterThan(TestSchema.COVERS_CALLS.get());
        }
        // An undetermined value's bucket is ANY: it meets every row, and covers is UNKNOWN there.
        Result.Table unknown = (Result.Table) routes("from route p, route q where covers(p.text, q.text) and q.text == \"/c\" select p.text, q.text");
        assertThat(unknown.rows()).extracting(row -> row.value().get(0) + " " + row.truth()).contains("/** TRUE", "/c TRUE", "null UNKNOWN");
        // 10 routes, bucketed a: 3, b: 2, c: 2, ANY: 3. Without keys, every pair; with them, a pattern of a bucket meets
        // that bucket's routes and the ANY ones, and an ANY pattern every route: 3 * 6 + 2 * 5 + 2 * 5 + 3 * 10.
        TestSchema.COVERS_CALLS.set(0);
        TestSchema.COVERS_ALL_CALLS.set(0);
        routes("from route p, route q where covers(p.text, q.text) select p.text, q.text");
        routes("from route p, route q where coversAll(p.text, q.text) select p.text, q.text");
        assertThat(TestSchema.COVERS_ALL_CALLS.get()).isEqualTo(100);
        assertThat(TestSchema.COVERS_CALLS.get()).isEqualTo(68);
    }

    /**
     * Where something before the keyed call may do more than read rows (a function, here), or the keyed call isn't on
     * the last binding, nothing is bucketed: skipping a row would skip that too. The answer is the same either way.
     */
    @Test
    void aKeyedJoinIsBucketedOnlyWhereSkippingChangesNothing() {
        for (String query : List.of("from route p, route q, item i where %s(p.text, q.text) select p.text, i.name",
                "from item i, route p, route q where within(i) and %s(p.text, q.text) select p.text, q.text")) {
            TestSchema.COVERS_CALLS.set(0);
            TestSchema.COVERS_ALL_CALLS.set(0);
            Result.Table keyed = (Result.Table) routes(query.formatted("covers"));
            Result.Table all = (Result.Table) routes(query.formatted("coversAll"));
            assertThat(keyed.rows()).as(query).isEqualTo(all.rows());
            assertThat(TestSchema.COVERS_CALLS.get()).as(query).isEqualTo(TestSchema.COVERS_ALL_CALLS.get());
        }
    }

    /**
     * A keyed call whose argument known before the last binding looks something up ({@code p.seen}, which reads a
     * setting) is bucketed: only the argument on the binding's row must read only rows. The answer, completeness,
     * diagnostics and settings read are those without keys. Where no row reaches the call, the lookup isn't kept: the
     * statement reads no setting, as without keys. Where the argument on the binding's row looks something up, nothing is
     * bucketed.
     */
    @Test
    void aKeyedJoinOnALookedUpOuterArgumentIsBucketed() {
        for (String where : List.of("%s(p.seen, q.text)", "%s(q.text, p.seen)", "false and %s(p.seen, q.text)")) {
            TestSchema.COVERS_CALLS.set(0);
            TestSchema.COVERS_ALL_CALLS.set(0);
            Result.Table keyed = (Result.Table) routes("from route p, route q where " + where.formatted("covers") + " select p.text, q.text");
            Result.Table all = (Result.Table) routes("from route p, route q where " + where.formatted("coversAll") + " select p.text, q.text");
            assertThat(keyed.rows()).as(where).isEqualTo(all.rows());
            assertThat(keyed.completeness()).as(where).isEqualTo(all.completeness());
            assertThat(keyed.diagnostics()).as(where).isEqualTo(all.diagnostics());
            assertThat(keyed.settings()).as(where).isEqualTo(all.settings());
            assertThat(keyed.render()).as(where).isEqualTo(all.render().replace("coversAll", "covers"));
            if (where.startsWith("false")) {
                assertThat(keyed.rows()).isEmpty();
                assertThat(keyed.settings()).as(where).isEmpty();
            } else {
                assertThat(keyed.rows()).isNotEmpty();
                assertThat(keyed.settings()).as(where).containsKey("maxDepth");
                // The first outer row reads maxDepth first, so it binds every row; the other nine are bucketed.
                assertThat(TestSchema.COVERS_ALL_CALLS.get()).as(where).isEqualTo(100);
                assertThat(TestSchema.COVERS_CALLS.get()).as(where).isLessThan(100);
            }
        }
        // The looked-up argument on the binding's row: every pair is compared.
        TestSchema.COVERS_CALLS.set(0);
        TestSchema.COVERS_ALL_CALLS.set(0);
        Result.Table keyed = (Result.Table) routes("from route p, route q where covers(p.text, q.seen) select p.text, q.text");
        Result.Table all = (Result.Table) routes("from route p, route q where coversAll(p.text, q.seen) select p.text, q.text");
        assertThat(keyed.rows()).isEqualTo(all.rows());
        assertThat(TestSchema.COVERS_CALLS.get()).isEqualTo(TestSchema.COVERS_ALL_CALLS.get()).isEqualTo(100);
    }

    /** Each row's columns, as they print, after its name. */
    private static List<String> lines(Result.Table table) {
        return table.rows().stream().map(row -> row.value().stream().map(String::valueOf).collect(Collectors.joining(" ")) + " " + row.truth())
                .toList();
    }

    /**
     * A missing element (past the end of a list that has a value) equals nothing: == is FALSE, != TRUE as not == is, and
     * < and > FALSE, and the row stays; in an or, the other side decides. Selected, it still drops the row. An element of
     * an undetermined list still compares as UNKNOWN.
     */
    @Test
    void aMissingElementEqualsNothing() {
        // a has one divisor and one letter, b two divisors and one letter; c's lists are undetermined.
        Result.Table compared = (Result.Table) run("""
                from item i
                select i.name, divisors(i)[1] == 2, divisors(i)[1] != 2, not divisors(i)[1] == 2, divisors(i)[1] < 2, divisors(i)[1] > 1,
                    letters(i)[3] == letters(i)[4], letters(i)[3] != letters(i)[4]
                """);
        assertThat(lines(compared)).containsExactly("a FALSE TRUE TRUE FALSE FALSE FALSE TRUE TRUE", "b TRUE FALSE FALSE FALSE TRUE FALSE TRUE TRUE",
                "c UNKNOWN UNKNOWN UNKNOWN UNKNOWN UNKNOWN UNKNOWN UNKNOWN UNKNOWN");
        assertThat(compared.rows().getFirst().evidence()).extracting(evidence -> evidence.render())
                .contains("the list has 1 element, so no element 1 @ -");
        assertThat(lines((Result.Table) run("from item i where divisors(i)[1] != 2 select i.name"))).containsExactly("a TRUE", "c UNKNOWN");
        assertThat(lines((Result.Table) run("from item i where divisors(i)[1] == 2 or i.name == \"a\" select i.name")))
                .containsExactly("a TRUE", "b TRUE", "c UNKNOWN");
        // Selected, there is no element, and the row drops.
        assertThat(lines((Result.Table) run("from item i select i.name, divisors(i)[1]"))).containsExactly("b 2 TRUE", "c null UNKNOWN");
    }

    /**
     * The one rule: a value that doesn't exist, with nothing in doubt, equals nothing. A call whose function has no value
     * for a row (half of an odd size), and a qualified attribute or a variant's attribute on a row of another annotation
     * or variant, are FALSE against anything with ==, TRUE with !=, FALSE with < and >, in in and in the string tests.
     * !f(x) keeps its opt-in UNKNOWN, and an undetermined value (c's half) stays UNKNOWN.
     */
    @Test
    void aValueThatDoesntExistEqualsNothing() {
        Result.Table calls = (Result.Table) run("""
                from item i select i.name, half(i) == 1, half(i) != 1, half(i) < 5, half(i) in divisors(i), str(half(i)) == "1",
                    !half(i) == 1
                """);
        assertThat(lines(calls)).containsExactly("a FALSE TRUE FALSE FALSE FALSE UNKNOWN UNKNOWN", "b TRUE FALSE TRUE TRUE TRUE TRUE TRUE",
                "c UNKNOWN UNKNOWN UNKNOWN UNKNOWN UNKNOWN UNKNOWN UNKNOWN");
        assertThat(calls.rows().getFirst().evidence()).extracting(evidence -> evidence.render()).contains("1 is odd @ data!/items:1");
        assertThat(lines((Result.Table) run("from item i where half(i) != 1 select i.name"))).containsExactly("a TRUE", "c UNKNOWN");
        Result.Table qualified = (Result.Table) run("""
                from mark m where m == @Marker or m == @Other
                select m.klass, m.@Marker.note == "first", m.@Marker.note != "first", m.@Other.level == "high", startsWith(m.@Other.level, "h"),
                    "x" in m.@Marker.tags
                """);
        assertThat(lines(qualified)).containsExactly("com.example.A TRUE FALSE FALSE FALSE TRUE TRUE",
                "com.example.B FALSE TRUE TRUE TRUE FALSE TRUE", "com.example.B FALSE TRUE FALSE FALSE FALSE TRUE");
        Result.Table variants = (Result.Table) run("from figure f select f.kind, f.*ring.inner == 1, f.*ring.inner != 1");
        assertThat(lines(variants)).contains("circle FALSE TRUE TRUE", "ring TRUE FALSE TRUE");
    }

    /**
     * {@code value in list}, or {@code list *= value}: the or of == with each element, so TRUE where one equals the
     * value, FALSE where none does (an empty list included), UNKNOWN where the list is undetermined or, short of a match,
     * the value is; a missing element is in nothing.
     */
    @Test
    void membershipIsTheOrOfEquality() {
        Result.Table marks = (Result.Table) run("""
                from mark m where m == @Marker select m.klass, "y" in m.tags, m.tags *= "z", m.tags[1] in m.tags, not "y" in m.tags
                """);
        assertThat(lines(marks)).containsExactly("com.example.A TRUE FALSE TRUE FALSE TRUE", "com.example.B FALSE TRUE FALSE TRUE TRUE");
        // a's half has no value, UNKNOWN under '!'; b's is 1; c's is undetermined. [1:1] is an empty list.
        Result.Table items = (Result.Table) run("""
                from item i select i.name, "b" in letters(i), !half(i) in divisors(i), !half(i) in divisors(i)[1:1]
                """);
        assertThat(lines(items)).containsExactly("a FALSE UNKNOWN FALSE UNKNOWN", "b TRUE TRUE FALSE TRUE", "c UNKNOWN UNKNOWN UNKNOWN UNKNOWN");
        assertThat(lines((Result.Table) run("from item i where \"b\" in letters(i) or letters(i) *= \"a\" select i.name")))
                .containsExactly("a TRUE", "b TRUE", "c UNKNOWN");
    }

    /**
     * matches finds the pattern, anchored only where it says so; a pattern that isn't a literal, found not to be a Java
     * regular expression as the query runs, makes the test UNKNOWN, saying why (a literal one is a check error).
     */
    @Test
    void matchesFindsAJavaRegularExpression() {
        Result.Table found = (Result.Table) run("""
                from item i select i.name, matches("/api/v2/orders", "^/api/v[0-9]+/.*"), matches("/api/v2/orders", "v[0-9]"),
                    matches("/api/v2/orders", "^v[0-9]"), matches(i.name, i.name)
                """);
        assertThat(lines(found)).containsExactly("a TRUE TRUE FALSE TRUE TRUE", "b TRUE TRUE FALSE TRUE TRUE", "c TRUE TRUE FALSE TRUE UNKNOWN");
        Result.Table invalid = (Result.Table) run("""
                def matching(r: String) = from item i where matches(i.name, r) select i.name
                from matching("[") n select n
                """);
        assertThat(lines(invalid)).containsExactly("a UNKNOWN", "b UNKNOWN", "c UNKNOWN");
        assertThat(invalid.rows().getFirst().evidence()).extracting(evidence -> evidence.render())
                .containsExactly("\"[\" isn't a Java regular expression: Unclosed character class near index 0 @ -");
        assertThat(invalid.diagnostics()).isEmpty();
        assertThatThrownBy(() -> run("from item i where matches(i.name, \"[\") select i")).isInstanceOf(Queries.QueryException.class)
                .hasMessageContaining("error INVALID_REGEX: \"[\" isn't a Java regular expression: Unclosed character class near index 0");
    }

    /**
     * A narrowing of an earlier binding in the where clause counts for a later binding's source: a typed attribute is
     * spread, or navigated, where it is bound. A row the narrowing excludes doesn't read the source, so it adds no
     * diagnostics and leaves the result complete: m.value has no value on the other annotations' rows, and navigating
     * from no value would be partial.
     */
    @Test
    void aSourceReadsWhatTheWhereClauseNarrows() {
        Result.Table tags = (Result.Table) run("from mark m, m.tags* t where m == @Marker select m.klass, t");
        assertThat(lines(tags)).containsExactly("com.example.A x TRUE", "com.example.A y TRUE", "com.example.B z TRUE");
        assertThat(tags.completeness()).isEqualTo(Completeness.COMPLETE);
        Result.Table words = (Result.Table) run("from mark m, m.value.words w where m == @Labelled select m.klass, w");
        assertThat(lines(words)).containsExactly("com.example.C hello TRUE");
        assertThat(words.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(words.diagnostics()).isEmpty();
        // A union narrows where its members' attribute is aligned; an exists reads its sources the same way.
        assertThat(lines((Result.Table) run("from mark m, m.value.words w where m == @Labelled or m == @Captioned select m.klass, w")))
                .containsExactly("com.example.C hello TRUE", "com.example.C caption TRUE");
        assertThat(((Result.Truth) run("exists mark m, m.tags* t where m == @Marker and t == \"z\"")).answer().value()).isEqualTo(Tri.TRUE);
        assertThat(((Result.Truth) run("exists mark m, m.tags* t where m == @Marker and t == \"q\"")).answer().value()).isEqualTo(Tri.FALSE);
    }

    @Test
    void aRowDecidedByAnAssumptionSaysSo() {
        Result.Table table = (Result.Table) run("from item i where not big(i) select i.name assuming closed()");
        assertThat(table.rows()).extracting(row -> row.value().getFirst()).containsExactly("a", "b");
        assertThat(table.rows().get(0).assumptions()).isEmpty();
        assertThat(table.rows().get(1).assumptions()).containsExactly(TestSchema.CLOSED);
    }

    @Test
    void nothingRunsWhileTheDocumentHasErrors() {
        assertThatThrownBy(() -> Queries.run("t", "exists item i\nfrom item i where i.size == \"x\" select i", scan))
                .isInstanceOf(Queries.QueryException.class)
                .hasMessageContaining("t:2:19: error TYPE_MISMATCH: Can't compare an Int with a String");
    }

    /**
     * A statement whose evaluation runs out of Java stack keeps the rows it found before, partial, with a
     * {@code STACK_OVERFLOW} warning; an {@code exists} is UNKNOWN, never FALSE; and the next statement runs as usual.
     */
    @Test
    void aStatementThatRunsOutOfStackIsPartial() {
        Result.Table table = (Result.Table) run("from item i select i.name, deep(i)");
        assertThat(table.rows()).extracting(row -> row.value().getFirst()).containsExactly("a", "b");
        assertThat(table.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(table.diagnostics()).anySatisfy(diagnostic -> {
            assertThat(diagnostic.code()).isEqualTo("STACK_OVERFLOW");
            assertThat(diagnostic.message()).startsWith("the statement ran out of Java stack: the rows after these weren't read");
        });

        Result.Truth truth = (Result.Truth) run("exists item i where deep(i) > 100");
        assertThat(truth.answer().value()).isEqualTo(Tri.UNKNOWN);
        assertThat(truth.completeness()).isEqualTo(Completeness.PARTIAL);
        assertThat(truth.render()).contains("exists ran out of Java stack with no TRUE row");

        Result.Table next = (Result.Table) run("from item i where i.size < 10 select i.name, deep(i)");
        assertThat(next.completeness()).isEqualTo(Completeness.COMPLETE);
        assertThat(next.rows()).extracting(row -> row.value()).containsExactly(List.of("a", 1L), List.of("b", 2L));
    }
}
