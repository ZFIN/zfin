package org.zfin.uniprot.secondary;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.zfin.uniprot.task.UniprotSecondaryTermLoadTask;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.nio.file.Files;

import static org.junit.Assert.*;

/**
 * ZFIN-10580 (from PR #2129, ZFIN-10619): the secondary load's ACTION_SIZE_ERROR_THRESHOLD job parameter must never
 * lower a higher setting on the server by accident. A blank parameter leaves the environment variable in charge.
 * The parameter is named ACTION_SIZE_ERROR_THRESHOLD_OVERRIDE so it does not shadow that variable in the build environment.
 */
public class ActionSizeThresholdTest {

    private static final long DEFAULT = 30_000;

    @Test
    public void blankPropertyLeavesTheEnvironmentVariableInCharge() {
        // the regression this design exists for: the job runs with the parameter untouched
        assertEquals(50_000, UniprotSecondaryTermLoadTask.resolveThreshold("", "50000", DEFAULT));
        assertEquals(50_000, UniprotSecondaryTermLoadTask.resolveThreshold(null, "50000", DEFAULT));
        assertEquals(50_000, UniprotSecondaryTermLoadTask.resolveThreshold("   ", "50000", DEFAULT));
    }

    @Test
    public void explicitPropertyWinsOverTheEnvironmentVariable() {
        assertEquals(40_000, UniprotSecondaryTermLoadTask.resolveThreshold("40000", "50000", DEFAULT));
        assertEquals(60_000, UniprotSecondaryTermLoadTask.resolveThreshold(" 60000 ", "50000", DEFAULT));
    }

    @Test
    public void environmentVariableWinsOverTheDefault() {
        assertEquals(50_000, UniprotSecondaryTermLoadTask.resolveThreshold(null, "50000", DEFAULT));
    }

    @Test
    public void bothUnsetOrBlankGivesTheDefault() {
        assertEquals(DEFAULT, UniprotSecondaryTermLoadTask.resolveThreshold(null, null, DEFAULT));
        assertEquals(DEFAULT, UniprotSecondaryTermLoadTask.resolveThreshold("", "", DEFAULT));
        assertEquals(DEFAULT, UniprotSecondaryTermLoadTask.resolveThreshold(" ", "\t", DEFAULT));
    }

    @Test(expected = IllegalArgumentException.class)
    public void nonNumericPropertyIsRejected() {
        UniprotSecondaryTermLoadTask.resolveThreshold("lots", "50000", DEFAULT);
    }

    @Test(expected = IllegalArgumentException.class)
    public void nonNumericEnvironmentVariableIsRejectedWhenItIsTheOneUsed() {
        UniprotSecondaryTermLoadTask.resolveThreshold("", "lots", DEFAULT);
    }

    @Test
    public void jenkinsJobParameterDefaultsToBlankAndIsPassedToGradle() throws Exception {
        File config = new File("server_apps/jenkins/jobs/UniProt-Secondary-Term-Load/config.xml");
        assertTrue("run from the project root: " + config.getAbsolutePath(), config.exists());
        var doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(config);
        NodeList params = doc.getElementsByTagName("hudson.model.StringParameterDefinition");
        Element threshold = null;
        for (int i = 0; i < params.getLength(); i++) {
            Element p = (Element) params.item(i);
            if ("ACTION_SIZE_ERROR_THRESHOLD_OVERRIDE".equals(p.getElementsByTagName("name").item(0).getTextContent())) {
                threshold = p;
            }
        }
        assertNotNull("the job needs an ACTION_SIZE_ERROR_THRESHOLD_OVERRIDE parameter", threshold);
        assertEquals("a non-blank default would override the server's setting on every run", "",
                threshold.getElementsByTagName("defaultValue").item(0).getTextContent().trim());
        assertTrue(threshold.getElementsByTagName("description").item(0).getTextContent().startsWith("Blank = use the server's setting"));
        assertTrue("the job must pass the parameter to gradle as a system property",
                Files.readString(config.toPath()).contains("\"-DACTION_SIZE_ERROR_THRESHOLD=$ACTION_SIZE_ERROR_THRESHOLD_OVERRIDE\""));
        // a parameter named like the environment variable would shadow the server's setting with a blank (Jenkins
        // puts every parameter, blank or not, in the build environment, replacing an inherited variable of that name)
        for (int i = 0; i < params.getLength(); i++) {
            assertNotEquals("ACTION_SIZE_ERROR_THRESHOLD", ((Element) params.item(i)).getElementsByTagName("name").item(0).getTextContent());
        }
    }

    @Test
    public void consoleGradleForwardsTheSystemPropertyToTheForkedJvm() throws Exception {
        String gradle = Files.readString(new File("console.gradle").toPath());
        assertTrue(gradle.contains("systemProperty \"ACTION_SIZE_ERROR_THRESHOLD\", System.getProperty(\"ACTION_SIZE_ERROR_THRESHOLD\", \"\")"));
    }
}
