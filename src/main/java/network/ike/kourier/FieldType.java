package network.ike.kourier;

/**
 * The field data types the proposed patterns use, each with the starter-set data type concept
 * it stands for and the protobuf {@code Field} member that carries its value.
 */
public enum FieldType {
    /** Text. */
    STRING("String", "string_value"),
    /** One concept. */
    CONCEPT("Concept", "public_id"),
    /** One component of any kind: a concept, a semantic, a pattern or a STAMP. */
    COMPONENT("Component", "public_id"),
    /** An ordered list of components. */
    ID_LIST("Component id list", "public_ids"),
    /** An unordered set of components. */
    ID_SET("Component id set", "public_idset"),
    /** A tree of vertices. */
    DITREE("DiTree", "di_tree"),
    /** A 64-bit integer. */
    LONG("Long", "long"),
    /** A 32-bit floating point number. */
    FLOAT("Float", "float_value"),
    /** True or false. */
    BOOLEAN("Boolean", "boolean_value"),
    /** A point in time, in epoch milliseconds. */
    INSTANT("Instant", "time_value"),
    /** Bytes. */
    BYTE_ARRAY("Byte array", "bytes_value");

    private final String dataTypeName;
    private final String protobufMember;

    FieldType(String dataTypeName, String protobufMember) {
        this.dataTypeName = dataTypeName;
        this.protobufMember = protobufMember;
    }

    /**
     * The everyday name of the starter-set data type concept.
     *
     * @return the data type's name
     */
    public String dataTypeName() {
        return dataTypeName;
    }

    /**
     * The member of the protobuf {@code Field} message that carries a value of this type.
     *
     * @return the protobuf member name
     */
    public String protobufMember() {
        return protobufMember;
    }
}
