package network.ike.kourier.golden;

import dev.ikm.tinkar.schema.DiTree;
import dev.ikm.tinkar.schema.Field;
import dev.ikm.tinkar.schema.IntToIntMap;
import dev.ikm.tinkar.schema.PublicId;
import dev.ikm.tinkar.schema.SemanticChronology;
import dev.ikm.tinkar.schema.StampVersion;
import dev.ikm.tinkar.schema.TinkarMsg;
import dev.ikm.tinkar.schema.Vertex;
import network.ike.kourier.Commit;
import network.ike.kourier.Ids;
import network.ike.kourier.KourierException;
import network.ike.kourier.KourierFile;
import network.ike.kourier.KourierPattern;
import network.ike.kourier.KourierTerm;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Prints a kourier file for a reader: each commit, each record and each field, with the names
 * of the concepts and patterns the contract knows in place of their UUIDs.
 */
public final class KourierDump {

    private static final String[] EXISTING = {"ANF statement", "ANF statement kind", "ANF context", "ANF topic",
            "ANF disposition", "Request circumstance", "Performance circumstance", "ANF statement tree",
            "Action outcome", "Outcome message", "Local module"};

    private KourierDump() {
    }

    /**
     * Prints a kourier: a header with its UUID and heads, then each commit in canonical order.
     *
     * @param commits the kourier's commits
     * @param extra   further names by UUID, such as service names
     * @return the readable text
     */
    public static String kourier(List<Commit> commits, Map<UUID, String> extra) {
        Map<UUID, String> names = names(extra);
        List<Commit> ordered = KourierFile.order(commits);
        StringBuilder out = new StringBuilder();
        out.append("kourier ").append(ordered.getFirst().kourier()).append('\n');
        out.append("commits ").append(ordered.size()).append('\n');
        for (Commit head : KourierFile.heads(ordered)) {
            out.append("head    ").append(head.id()).append("  commit hash ").append(hex(head.hash())).append('\n');
        }
        int number = 0;
        for (Commit commit : ordered) {
            number++;
            out.append("\n== commit ").append(number).append(": ").append(commit.id()).append('\n');
            stamp(out, commit.stampVersion(), names);
            for (TinkarMsg record : commit.records()) {
                record(out, record, names);
            }
            out.append("  seal\n");
            semantic(out, commit.seal(), names, "    ");
        }
        return out.toString();
    }

    /**
     * Prints any file of length-delimited {@code TinkarMsg} messages, such as a registry file.
     *
     * @param bytes the file's bytes
     * @param extra further names by UUID
     * @return the readable text
     */
    public static String messages(byte[] bytes, Map<UUID, String> extra) {
        Map<UUID, String> names = names(extra);
        StringBuilder out = new StringBuilder();
        InputStream in = new ByteArrayInputStream(bytes);
        try {
            TinkarMsg message;
            while ((message = TinkarMsg.parseDelimitedFrom(in)) != null) {
                if (message.hasStampChronology()) {
                    out.append("stamp ").append(Ids.uuid(message.getStampChronology().getPublicId())).append('\n');
                    stamp(out, message.getStampChronology().getFirstStampVersion(), names);
                } else {
                    record(out, message, names);
                }
            }
        } catch (IOException e) {
            throw new KourierException("The file could not be read.", e);
        }
        return out.toString();
    }

    private static Map<UUID, String> names(Map<UUID, String> extra) {
        Map<UUID, String> names = new HashMap<>(extra);
        for (KourierTerm term : KourierTerm.values()) {
            names.put(term.id(), term.termName());
        }
        for (KourierPattern pattern : KourierPattern.values()) {
            names.put(pattern.id(), pattern.patternName());
        }
        for (String existing : EXISTING) {
            names.put(Ids.foundation(existing), existing);
        }
        names.put(Ids.ACTIVE_STATE, "Active state");
        names.put(Ids.DEVELOPMENT_PATH, "Development path");
        names.put(Ids.CONCEPT_REFERENCE, "Concept reference");
        return names;
    }

    private static void stamp(StringBuilder out, StampVersion stamp, Map<UUID, String> names) {
        out.append("  status ").append(name(stamp.getStatusPublicId(), names))
                .append(" | time ").append(Instant.ofEpochMilli(stamp.getTime()))
                .append(" | author ").append(name(stamp.getAuthorPublicId(), names))
                .append(" | module ").append(name(stamp.getModulePublicId(), names))
                .append(" | path ").append(name(stamp.getPathPublicId(), names)).append('\n');
    }

    private static void record(StringBuilder out, TinkarMsg record, Map<UUID, String> names) {
        if (record.hasConceptChronology()) {
            out.append("  concept ").append(name(record.getConceptChronology().getPublicId(), names)).append('\n');
        } else {
            SemanticChronology semantic = record.getSemanticChronology();
            out.append("  semantic ").append(Ids.uuid(semantic.getPublicId())).append('\n');
            semantic(out, semantic, names, "    ");
        }
    }

    private static void semantic(StringBuilder out, SemanticChronology semantic, Map<UUID, String> names,
                                 String indent) {
        KourierPattern pattern = KourierPattern.of(Ids.uuid(semantic.getPatternForSemanticPublicId()));
        out.append(indent).append("pattern ").append(name(semantic.getPatternForSemanticPublicId(), names))
                .append('\n');
        out.append(indent).append("on      ").append(name(semantic.getReferencedComponentPublicId(), names))
                .append('\n');
        List<Field> fields = semantic.getSemanticVersions(0).getFieldsList();
        for (int i = 0; i < fields.size(); i++) {
            String label = pattern == null ? "field " + i : pattern.fields().get(i).meaningName();
            out.append(indent).append("- ").append(label).append(": ");
            field(out, fields.get(i), names, indent + "    ");
            out.append('\n');
        }
    }

    private static void field(StringBuilder out, Field field, Map<UUID, String> names, String indent) {
        switch (field.getValueCase()) {
            case STRING_VALUE -> out.append('"').append(field.getStringValue()).append('"');
            case BOOLEAN_VALUE -> out.append(field.getBooleanValue());
            case FLOAT_VALUE -> out.append(field.getFloatValue());
            case TIME_VALUE -> out.append(Instant.ofEpochMilli(field.getTimeValue()));
            case LONG -> out.append(field.getLong().getValue());
            case BYTES_VALUE -> {
                byte[] bytes = field.getBytesValue().toByteArray();
                out.append(bytes.length).append(" bytes ");
                if (bytes.length <= 256) {
                    out.append(hex(bytes));
                } else {
                    out.append("with SHA-256 ").append(hex(Ids.digest("SHA-256").digest(bytes)));
                }
            }
            case PUBLIC_ID -> out.append(name(field.getPublicId(), names));
            case PUBLIC_IDS -> out.append(names(field.getPublicIds().getPublicIdsList(), names, "[", "]"));
            case PUBLIC_IDSET -> out.append(names(field.getPublicIdset().getPublicIdsList(), names, "{", "}"));
            case DI_TREE -> tree(out, field.getDiTree(), names, indent);
            default -> out.append(field.getValueCase());
        }
    }

    private static void tree(StringBuilder out, DiTree tree, Map<UUID, String> names, String indent) {
        int[] parent = new int[tree.getVerticesCount()];
        Arrays.fill(parent, -1);
        for (IntToIntMap edge : tree.getPredecessorMapList()) {
            parent[edge.getSource()] = edge.getTarget();
        }
        out.append("tree of ").append(tree.getVerticesCount()).append(" vertices");
        for (Vertex vertex : tree.getVerticesList()) {
            int depth = 0;
            for (int at = vertex.getIndex(); parent[at] >= 0; at = parent[at]) {
                depth++;
            }
            out.append('\n').append(indent).append("  ".repeat(depth)).append(vertex.getIndex()).append(' ')
                    .append(name(vertex.getMeaningPublicId(), names));
            for (Vertex.Property property : vertex.getPropertiesList()) {
                out.append(" [").append(name(property.getPublicId(), names)).append(" = ");
                field(out, property.getField(), names, indent);
                out.append(']');
            }
        }
    }

    private static String names(List<PublicId> ids, Map<UUID, String> names, String open, String close) {
        List<String> parts = new ArrayList<>();
        for (PublicId id : ids) {
            parts.add(name(id, names));
        }
        return open + String.join(", ", parts) + close;
    }

    private static String name(PublicId id, Map<UUID, String> names) {
        UUID uuid = Ids.uuid(id);
        String name = names.get(uuid);
        return name == null ? uuid.toString() : name + " <" + uuid.toString().substring(0, 8) + ">";
    }

    private static String hex(byte[] bytes) {
        return HexFormat.of().formatHex(bytes);
    }
}
