package dev.crain.bjteprobe.cli;

import static org.assertj.core.api.Assertions.assertThat;

import com.google.gson.JsonParser;
import com.google.gson.Strictness;
import com.google.gson.stream.JsonReader;
import java.io.StringReader;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The hand-written JSON writer, checked against an independent parser. */
class JsonTest {
    @Test
    void writesEveryKindOfValue() {
        Map<String, Object> object = new LinkedHashMap<>();
        object.put("s", "x");
        object.put("n", 42L);
        object.put("i", -1);
        object.put("t", true);
        object.put("f", false);
        object.put("z", null);
        object.put("a", Arrays.asList(1L, "two", null, List.of()));
        object.put("o", Map.of());
        assertThat(Json.write(object)).isEqualTo("{\"s\":\"x\",\"n\":42,\"i\":-1,\"t\":true,\"f\":false,\"z\":null,\"a\":[1,\"two\",null,[]],\"o\":{}}");
    }

    @Test
    void escapesInFull() {
        assertThat(Json.write("q\"b\\s/")).isEqualTo("\"q\\\"b\\\\s/\"");
        assertThat(Json.write("\n\r\t\b\f")).isEqualTo("\"\\n\\r\\t\\b\\f\"");
        assertThat(Json.write("\u0000\u0001\u001f\u007f")).isEqualTo("\"\\u0000\\u0001\\u001f\\u007f\"");
        assertThat(Json.write("\u2028\u2029")).isEqualTo("\"\\u2028\\u2029\"");
        // Outside the BMP: a surrogate pair, written as itself (UTF-8 makes it four bytes).
        assertThat(Json.write("a😀b")).isEqualTo("\"a😀b\"");
        // A lone surrogate can't be encoded, so it is escaped.
        assertThat(Json.write("\uD83D|\uDE00")).isEqualTo("\"\\ud83d|\\ude00\"");
        assertThat(Json.write("é ü 日本")).isEqualTo("\"é ü 日本\"");
    }

    /** Every string of every char, and some pairs, round-trips through a strict parser. */
    @Test
    void everyCharRoundTrips() {
        StringBuilder all = new StringBuilder();
        for (char c = 0; c < Character.MIN_SURROGATE; c++) {
            all.append(c);
        }
        for (int c = Character.MAX_SURROGATE + 1; c <= 0xFFFF; c++) {
            all.append((char) c);
        }
        all.appendCodePoint(0x1F600).appendCodePoint(0x10FFFF).appendCodePoint(0x10000);
        assertThat(parse(Json.write(all.toString()))).isEqualTo(all.toString());
        assertThat(Json.write(all.toString())).doesNotContain("\n", "\r", "\u2028");
    }

    private static String parse(String json) {
        JsonReader reader = new JsonReader(new StringReader(json));
        reader.setStrictness(Strictness.STRICT);
        return JsonParser.parseReader(reader).getAsString();
    }
}
