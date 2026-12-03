package org.zfin.publication.presentation;

import com.fasterxml.jackson.annotation.JsonView;
import jakarta.servlet.http.HttpServletRequest;
import org.apache.commons.lang3.StringUtils;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseBody;
import org.zfin.framework.api.JsonResultResponse;
import org.zfin.framework.api.Pagination;
import org.zfin.framework.api.View;
import org.zfin.framework.presentation.PaginationResult;
import org.zfin.publication.repository.PublicationRepository;
import org.zfin.wiki.presentation.Version;

import java.time.LocalDateTime;
import java.util.List;

/**
 * Developer page listing the NCBI Gene and RefSeq db_links attributed to a publication.
 * Both the page and its data endpoint live under /devtool, so security.xml limits them to root.
 */
@Controller
@RequestMapping("/devtool/publication-ncbi-links")
public class PublicationNcbiLinksController {

    @Autowired
    private PublicationRepository publicationRepository;

    @Autowired
    private HttpServletRequest request;

    /**
     * Offers the publications that have links as a dropdown. Only one of those can be shown, so an
     * ID from a hand-edited URL that is not in the list shows nothing.
     */
    @GetMapping
    public String page(@RequestParam(value = "pubID", required = false) String pubID, Model model) {
        List<PublicationWithNcbiLinks> publications = publicationRepository.getPublicationsWithNcbiLinks();
        String selected = StringUtils.trimToNull(pubID);
        model.addAttribute("publications", publications);
        model.addAttribute("selectedPubID",
            publications.stream().anyMatch(p -> p.zdbID().equals(selected)) ? selected : null);
        return "dev-tools/publication-ncbi-links";
    }

    @ResponseBody
    @JsonView(View.API.class)
    @GetMapping("/{pubID}/data")
    public JsonResultResponse<PublicationNcbiLink> data(@PathVariable String pubID,
                                                        @RequestParam(value = "filter.zdbID", required = false) String zdbID,
                                                        @RequestParam(value = "filter.symbol", required = false) String symbol,
                                                        @RequestParam(value = "filter.accession", required = false) String accession,
                                                        @RequestParam(value = "filter.type", required = false) String type,
                                                        @RequestParam(value = "filter.assembly", required = false) String assembly,
                                                        @RequestParam(value = "filter.dblinkDate", required = false) String dblinkDate,
                                                        @Version Pagination pagination) {
        LocalDateTime startTime = LocalDateTime.now();
        PublicationNcbiLinkFilter filter = PublicationNcbiLinkFilter.fromRequest(zdbID, symbol, accession, type, assembly, dblinkDate);
        PaginationResult<PublicationNcbiLink> links = publicationRepository.getNcbiLinksByPublication(pubID, filter, pagination);
        JsonResultResponse<PublicationNcbiLink> response = new JsonResultResponse<>();
        response.setTotal(links.getTotalCount());
        response.setResults(links.getPopulatedResults());
        PublicationNcbiLinkFacets facets = publicationRepository.getNcbiLinkFacets(pubID, filter);
        response.addSupplementalData("linkTypes", PublicationNcbiLinkFacets.options(facets.types()));
        response.addSupplementalData("linkTypeCounts", facets.types());
        response.addSupplementalData("assemblies", PublicationNcbiLinkFacets.options(facets.assemblies()));
        response.addSupplementalData("assemblyCounts", facets.assemblies());
        response.addSupplementalData("dblinkDates", PublicationNcbiLinkFacets.options(facets.dblinkDates()));
        response.addSupplementalData("dblinkDateCounts", facets.dblinkDates());
        response.setHttpServletRequest(request);
        response.calculateRequestDuration(startTime);
        return response;
    }
}
