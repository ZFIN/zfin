package org.zfin.publication.presentation;

/**
 * A publication that has NCBI Gene or RefSeq db_links attributed to it, with how many.
 */
public record PublicationWithNcbiLinks(String zdbID, String title, long linkCount) {
}
