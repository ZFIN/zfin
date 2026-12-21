package org.zfin.zirc.entity;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.Test;
import org.zfin.zirc.api.ZircFormSchema;
import org.zfin.zirc.api.ZircPhenotypeFormSchema;

import java.util.List;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

/**
 * ZFIN-10617: the yes / no / unknown answer, from PATCH value through the
 * entity's two columns and back out to JSON. ZFIN-10636 adds the submission's
 * Background Changeable question.
 */
public class YesNoUnknownTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final JsonNodeFactory NODES = JsonNodeFactory.instance;

    @Test
    public void parsesEveryAcceptedValue() {
        assertNull(YesNoUnknown.fromJson(null));
        assertNull(YesNoUnknown.fromJson(NODES.nullNode()));
        assertEquals(YesNoUnknown.YES, YesNoUnknown.fromJson(NODES.booleanNode(true)));
        assertEquals(YesNoUnknown.NO, YesNoUnknown.fromJson(NODES.booleanNode(false)));
        assertEquals(YesNoUnknown.UNKNOWN, YesNoUnknown.fromJson(NODES.textNode("unknown")));
    }

    /** A typo must not be coerced to "No", which is what JsonNode.asBoolean() would do. */
    @Test
    public void rejectsAnythingElse() {
        for (JsonNode bad : List.<JsonNode>of(
                NODES.textNode("Unknown"),
                NODES.textNode("yes"),
                NODES.textNode("true"),
                NODES.textNode(""),
                NODES.numberNode(0),
                NODES.arrayNode())) {
            assertThrows(bad.toString(), IllegalArgumentException.class, () -> YesNoUnknown.fromJson(bad));
        }
    }

    @Test
    public void serializesToTheWireValue() throws Exception {
        assertEquals("true", MAPPER.writeValueAsString(YesNoUnknown.YES));
        assertEquals("false", MAPPER.writeValueAsString(YesNoUnknown.NO));
        assertEquals("\"unknown\"", MAPPER.writeValueAsString(YesNoUnknown.UNKNOWN));
    }

    @Test
    public void roundTripsThroughTheEntityColumns() {
        // Homozygous Lethal lives on the phenotype since ZFIN-10672.
        Phenotype p = new Phenotype();
        assertNull(p.getHomozygousLethal());
        for (YesNoUnknown answer : YesNoUnknown.values()) {
            p.setHomozygousLethal(answer);
            assertEquals(answer, p.getHomozygousLethal());
        }
        p.setHomozygousLethal(null);
        assertNull(p.getHomozygousLethal());
    }

    /** Changing an "unknown" answer to Yes must clear the flag, or the read would still say unknown. */
    @Test
    public void answeringAfterUnknownClearsIt() {
        Phenotype p = new Phenotype();
        p.setBackgroundDependent(YesNoUnknown.UNKNOWN);
        p.setBackgroundDependent(YesNoUnknown.YES);
        assertEquals(YesNoUnknown.YES, p.getBackgroundDependent());
    }

    @Test
    public void homozygousLethalFieldDescriptorRoundTripsAndRejects() {
        ZircPhenotypeFormSchema.FieldDescriptor d = ZircPhenotypeFormSchema.FIELDS.get("/homozygousLethal");
        Phenotype p = new Phenotype();

        d.write().accept(p, NODES.textNode("unknown"));
        assertEquals(NODES.textNode("unknown"), d.read().apply(p));

        d.write().accept(p, NODES.booleanNode(false));
        assertEquals(NODES.booleanNode(false), d.read().apply(p));

        assertThrows(IllegalArgumentException.class, () -> d.write().accept(p, NODES.textNode("maybe")));
        assertEquals("a rejected value leaves the stored answer alone",
                YesNoUnknown.NO, p.getHomozygousLethal());
    }

    @Test
    public void phenotypeFieldDescriptorRoundTrips() {
        ZircPhenotypeFormSchema.FieldDescriptor d = ZircPhenotypeFormSchema.FIELDS.get("/backgroundDependent");
        Phenotype p = new Phenotype();

        d.write().accept(p, NODES.textNode("unknown"));
        assertEquals(NODES.textNode("unknown"), d.read().apply(p));

        d.write().accept(p, NODES.nullNode());
        JsonNode cleared = d.read().apply(p);
        assertTrue(cleared == null || cleared.isNull());
    }

    @Test
    public void lineSubmissionColumnsRoundTrip() {
        LineSubmission s = new LineSubmission();
        assertNull(s.getBackgroundChangeable());
        for (YesNoUnknown answer : YesNoUnknown.values()) {
            s.setBackgroundChangeable(answer);
            assertEquals(answer, s.getBackgroundChangeable());
        }
        s.setBackgroundChangeable(YesNoUnknown.UNKNOWN);
        s.setBackgroundChangeable(YesNoUnknown.NO);
        assertEquals("answering after Unknown clears the flag",
                YesNoUnknown.NO, s.getBackgroundChangeable());
        s.setBackgroundChangeable(null);
        assertNull(s.getBackgroundChangeable());
    }

    @Test
    public void submissionFieldDescriptorRoundTripsAndRejects() {
        ZircFormSchema.FieldDescriptor d = ZircFormSchema.FIELDS.get("/background/backgroundChangeable");
        LineSubmission s = new LineSubmission();

        d.write().accept(s, NODES.textNode("unknown"));
        assertEquals(NODES.textNode("unknown"), d.read().apply(s));

        d.write().accept(s, NODES.booleanNode(true));
        assertEquals(NODES.booleanNode(true), d.read().apply(s));

        assertThrows(IllegalArgumentException.class, () -> d.write().accept(s, NODES.textNode("maybe")));
        assertEquals("a rejected value leaves the stored answer alone",
                YesNoUnknown.YES, s.getBackgroundChangeable());

        d.write().accept(s, NODES.nullNode());
        JsonNode cleared = d.read().apply(s);
        assertTrue(cleared == null || cleared.isNull());
    }
}
