<%@ include file="/WEB-INF/jsp-include/tag-import.jsp" %>
<jsp:useBean id="formBean" class="org.zfin.feature.presentation.FeatureBean" scope="request"/>

<%-- A Complex feature (ZFIN-10622): one block per variant, each with everything a single-variant
     feature shows in its Variants section (see feature-view-variants.jsp and
     the mutation details in feature-view.jsp). --%>
<c:set var="hideLocationLink" value="${empty formBean.feature.affectedGenes || isDeficiency}"/>

<%-- The "Variant N" heading as a shaded bar across the top of its box. Only the variant's own
     heading: the nested "Effect on ..." section keeps the normal style. --%>
<style>
    .variant-box > .heading {
        margin: -1rem -1rem 0.75rem;
        padding: 0.5rem 1rem;
        background-color: #e9eff7;
        border-bottom: 1px solid #dee2e6;
        border-radius: 0.25rem 0.25rem 0 0;
        font-weight: bold;
    }
</style>

<c:forEach var="variant" items="${formBean.variantDisplays}">
    <%-- A box around each variant, so where one ends and the next begins is plain. --%>
    <div class="border rounded px-3 pt-3 mb-3">
    <z:section title="Variant ${variant.variantNumber}" sectionID="variant-${variant.variantNumber}" cssClass="variant-box">

        <z:attributeList>
            <z:attributeListItem label="Variant Type">
                ${variant.variantType}
            </z:attributeListItem>

            <z:attributeListItem label="Variant Location">
                <c:set var="location" value="${variant.location}"/>
                <c:if test="${!empty location}">
                    Chr ${location.chromosome}: <fmt:formatNumber value="${location.startLocation}" pattern="##,###"/>
                    <c:if test="${!empty location.endLocation && location.startLocation != location.endLocation}">
                        - <fmt:formatNumber value="${location.endLocation}" pattern="##,###"/>
                    </c:if>
                    <c:if test="${!empty location.assembly}">
                        (${location.assembly})
                    </c:if>
                    <c:forEach var="reference" items="${location.references}" end="0">
                        (<a href="/${reference.sourceZdbID}">1</a>)
                    </c:forEach>
                    <c:if test="${!hideLocationLink}">
                        <a href="/action/mapping/detail/${formBean.feature.zdbID}#physicalMapping">Details</a>
                    </c:if>
                </c:if>
            </z:attributeListItem>

            <z:attributeListItem label="Nucleotide Change">
                <span style="word-wrap: break-word;">${variant.nucleotideChange}</span>
            </z:attributeListItem>
        </z:attributeList>

        <z:section title="Effect on DNA/cDNA, transcript, protein (from publications)"
                   sectionID="variant-${variant.variantNumber}-effects">
            <zfin2:mutationDetailsAttributeList feature="${formBean.feature}"
                                                mutationDetails="${variant.mutationDetails}"
                                                dnaChangeAttributions="${variant.dnaChangeAttributions}"
                                                transcriptConsequenceAttributions="${variant.transcriptConsequenceAttributions}"
                                                proteinConsequenceAttributions="${variant.proteinConsequenceAttributions}"
                                                variantNumber="${variant.variantNumber}"/>
        </z:section>

    </z:section>
    </div>
</c:forEach>

<%-- One Variant Notes entry for the whole feature: the notes of type 'variant' curated on it. --%>
<z:attributeList>
    <z:attributeListItem label="Variant Notes">
        <z:ifHasData test="${!empty formBean.variantNotes}" noDataMessage="None">
            <c:forEach var="note" items="${formBean.variantNotes}" varStatus="loop">
                <div class="${loop.last ? '' : 'mb-2'}">
                    <zfin2:toggleTextLength
                            text="${note.note}"
                            idName="${zfn:generateRandomDomID()}"
                            shortLength="80"
                            section="variants"
                    />
                    <div>
                        <zfin:link entity="${note.publication}"/>
                    </div>
                </div>
            </c:forEach>
        </z:ifHasData>
    </z:attributeListItem>
</z:attributeList>
