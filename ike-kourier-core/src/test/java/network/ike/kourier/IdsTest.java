package network.ike.kourier;

import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Checks the identity arithmetic against identifiers the starter set has already published.
 */
class IdsTest {

    @Test
    void aFoundationNameDerivesTheUuidTheStarterSetPublished() {
        assertEquals(UUID.fromString("ed879041-2536-54fe-82c3-cabf993a62d8"), Ids.foundation("Annotation pattern"));
        assertEquals(UUID.fromString("21851b91-4199-5274-8f46-416d08880543"), Ids.foundation("ANF statement pattern"));
        assertEquals(UUID.fromString("61b5506f-5c62-571b-b62e-678837820b72"), Ids.foundation("ANF topic"));
        assertEquals(UUID.fromString("a0bdab4e-69db-559d-ac82-24e3f1af7702"), Ids.foundation("Action completed"));
    }

    @Test
    void aPublicIdReadsTheSameAsTextAndAsWords() {
        UUID uuid = Ids.foundation("ANF topic");
        dev.ikm.tinkar.schema.PublicId text = dev.ikm.tinkar.schema.PublicId.newBuilder()
                .addUuids(uuid.toString()).build();
        assertEquals(Ids.uuids(Ids.pb(uuid)), Ids.uuids(text));
    }
}
