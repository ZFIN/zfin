package org.zfin.marker.agr;

import org.junit.Test;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

public class AllianceNameFormatTest {

    @Test
    public void superscriptIsWrittenInAngleBrackets() {
        assertEquals("supt5h<fh20>", AllianceNameFormat.toFormatText("supt5h<sup>fh20</sup>"));
    }

    @Test
    public void everySuperscriptIsConvertedAndTheRestIsKept() {
        assertEquals("supt16h<sd45/+>; supt16h<kan1/+> (AB)",
            AllianceNameFormat.toFormatText("supt16h<sup>sd45/+</sup>; supt16h<sup>kan1/+</sup> (AB)"));
        assertEquals("hnf1ba<hi2169Tg/hi2169Tg>; jh1Tg",
            AllianceNameFormat.toFormatText("hnf1ba<sup>hi2169Tg/hi2169Tg</sup>; jh1Tg"));
    }

    @Test
    public void subscriptIsWrittenInAngleBrackets() {
        assertEquals("abc<1>", AllianceNameFormat.toFormatText("abc<sub>1</sub>"));
    }

    @Test
    public void nameWithoutTagsIsUnchanged() {
        assertEquals("jh1Tg (TU)", AllianceNameFormat.toFormatText("jh1Tg (TU)"));
        assertEquals("supt5h<fh20>", AllianceNameFormat.toFormatText("supt5h<fh20>"));
    }

    @Test
    public void missingNameStaysMissing() {
        assertNull(AllianceNameFormat.toFormatText(null));
    }

}
