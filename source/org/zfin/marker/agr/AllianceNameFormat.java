package org.zfin.marker.agr;

/**
 * Converts ZFIN names for the Alliance, which takes each name in two forms: displayText with HTML tags, for showing in
 * a browser, and formatText in plain notation, for searching and matching.
 */
public class AllianceNameFormat {

    private AllianceNameFormat() {
    }

    /**
     * Converts a ZFIN name to the plain notation of formatText, in which superscripts and subscripts are written in
     * angle brackets: <code>supt5h&lt;sup&gt;fh20&lt;/sup&gt;</code> becomes <code>supt5h&lt;fh20&gt;</code>.
     *
     * @param name a name with HTML superscripts or subscripts, or null
     * @return the name in plain notation, or null if there is no name
     */
    public static String toFormatText(String name) {
        if (name == null) {
            return null;
        }
        return name.replaceAll("(?i)<su[pb]>", "<").replaceAll("(?i)</su[pb]>", ">");
    }

}
