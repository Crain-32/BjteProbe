package dev.crain.bjteprobe.spring.beans;

import dev.crain.bjteprobe.code.TypeName;
import dev.crain.bjteprobe.codequery.CodeTypes;
import dev.crain.bjteprobe.query.schema.Attr;
import dev.crain.bjteprobe.query.schema.EntityType;

/** A row of the {@code libraryImport} relation: a library class an application configuration imports. Not expanded. */
public record LibraryImport(TypeName importedBy, TypeName imported) {
    public static final EntityType<LibraryImport> TYPE = EntityType.of("LibraryImport", LibraryImport.class,
            item -> item.importedBy().simpleName() + " -> " + item.imported());
    public static final Attr<LibraryImport, TypeName> IMPORTED_BY = TYPE.attr("importedBy", CodeTypes.TYPE, LibraryImport::importedBy);
    public static final Attr<LibraryImport, TypeName> IMPORTED = TYPE.attr("imported", CodeTypes.TYPE, LibraryImport::imported);
}
