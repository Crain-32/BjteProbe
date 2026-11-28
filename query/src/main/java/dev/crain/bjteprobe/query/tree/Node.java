package dev.crain.bjteprobe.query.tree;

/**
 * A node of the syntax tree. Nodes are records with value equality and no source positions, so a tree parsed from
 * text equals the one the Java DSL builds; the parser keeps positions to one side (see
 * {@link dev.crain.bjteprobe.query.text.Parsed#span}).
 */
public interface Node {
}
