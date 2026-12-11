package org.zfin.db.snapshot;

import org.junit.Test;

import java.io.StringReader;

import static org.junit.Assert.*;

public class ChurnRulesTest {

    private static ChurnRules rules(String registry) throws Exception {
        return ChurnRules.parse(new StringReader(registry));
    }

    @Test
    public void autoRules() throws Exception {
        ChurnRules r = rules("");
        assertTrue(r.isChurn("public.t", "created", "timestamp without time zone", false));
        assertTrue(r.isChurn("public.t", "d", "date", false));
        assertTrue(r.isChurn("public.t", "tm", "time with time zone", false));
        assertTrue(r.isChurn("public.t", "id", "integer", false));
        assertTrue(r.isChurn("public.t", "other_id", "bigint", false));
        assertTrue(r.isChurn("public.t", "anything", "integer", true));        // sole integer PK
        assertFalse(r.isChurn("public.t", "anything", "text", true));          // text PK is a real key
        assertFalse(r.isChurn("public.t", "mrkr_zdb_id", "text", false));
        assertFalse(r.isChurn("public.t", "other_id", "text", false));         // ZDB ids are text
        assertFalse(r.isChurn("public.t", "identity", "integer", false));      // not id / *_id
        assertFalse(r.isChurn("public.t", "paid", "integer", false));          // ends in "id" without underscore
    }

    @Test
    public void registryExcludeAddsAndIncludeRescues() throws Exception {
        ChurnRules r = rules("public.t exclude load_name,batch\npublic.t include other_id # keep this one\n");
        assertTrue(r.isChurn("public.t", "load_name", "text", false));
        assertTrue(r.isChurn("public.t", "batch", "text", false));
        assertFalse(r.isChurn("public.t", "other_id", "integer", false));
        assertTrue("other tables are not affected", r.isChurn("public.u", "other_id", "integer", false));
    }

    @Test
    public void includeBeatsExcludeAndAutoRules() throws Exception {
        ChurnRules r = rules("public.t exclude col\npublic.t include col\n");
        assertFalse(r.isChurn("public.t", "col", "text", false));
        r = rules("public.t include created_at\n");
        assertFalse("include beats the date rule", r.isChurn("public.t", "created_at", "timestamp without time zone", false));
        // the same column listed both ways: the later line wins
        r = rules("public.t include col\npublic.t exclude col\n");
        assertTrue(r.isChurn("public.t", "col", "text", false));
    }

    @Test
    public void registrySyntax() throws Exception {
        ChurnRules r = rules("# comment only\n\n   \npublic.t\texclude\ta,b   # trailing comment\nbadline exclude\n");
        assertEquals("exclude", r.directive("public.t", "a"));
        assertEquals("exclude", r.directive("public.t", "b"));
        assertNull(r.directive("badline", "exclude"));
    }

    @Test
    public void bundledRegistryLoads() throws Exception {
        // the shipped churn_columns.tsv is on the classpath next to the classes
        ChurnRules r = ChurnColumns.loadRegistry(null);
        assertEquals("include", r.directive("public.entrez_gene", "eg_acc_num"));
        assertFalse(r.isChurn("public.entrez_gene", "eg_acc_num", "integer", true));
    }

    @Test
    public void tableColumnsListsAreSemicolonSeparated() {
        ChurnRules.TableColumns tc = new ChurnRules.TableColumns("public", "t");
        tc.excluded.add("id");
        tc.excluded.add("created");
        tc.meaningful.add("name");
        assertEquals("id;created", tc.excludedList());
        assertEquals("name", tc.meaningfulList());
        assertEquals("public.t", tc.fqn());
    }
}
