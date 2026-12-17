package org.zfin.datatransfer.ensembl;

/**
 * One line of the load report. {@code section} is {@code gene} or {@code transcript}; {@code outcome} is the name the
 * HTML report groups by ({@code LOADED_NEW}, {@code XREF_CONFLICT}, {@code TYPE_WARNING}, ...).
 */
record EnsemblReportRow(String assembly, String section, String outcome, String zdbId, String symbol, String ensdarg,
                        String ensdart, String detail) {
}
