<%@ include file="/WEB-INF/jsp-include/tag-import.jsp" %>

<z:devtoolsPage title="Ensembl load: ${key}">
    <h2>Ensembl load result for <c:out value="${key}"/><c:if test="${not empty symbol}"> (<c:out value="${symbol}"/>)</c:if></h2>
    <p>What the last run of the weekly Ensembl load decided for this gene, and the evidence. The load report has the same rows. "Last changed" is when this result last differed from the run before; a run that decides the same leaves it as it was.</p>

    <c:if test="${not empty links}">
        <h3>Current Ensembl links in ZFIN</h3>
        <table class="searchresults" id="current-links">
            <tr><th>Database</th><th>ENSDARG</th><th>Attributions</th></tr>
            <c:forEach var="l" items="${links}">
                <tr><td><c:out value="${l[0]}"/></td><td><c:out value="${l[1]}"/></td><td><c:out value="${l[2]}"/></td></tr>
            </c:forEach>
        </table>
    </c:if>

    <h3>Decisions</h3>
    <c:choose>
        <c:when test="${empty results}">
            <p id="no-result">No row in ensembl_load_gene_result for <c:out value="${key}"/>: the load has not run, or did not consider it.</p>
        </c:when>
        <c:otherwise>
            <c:forEach var="r" items="${results}">
                <table class="searchresults" style="margin-bottom: 1em">
                    <c:forEach var="col" items="${columns}" varStatus="s">
                        <c:if test="${not empty r[s.index]}">
                            <tr><th style="text-align: left"><c:out value="${col == 'elgr_run_date' ? 'last changed' : fn:replace(fn:substringAfter(col, 'elgr_'), '_', ' ')}"/></th>
                                <td><c:out value="${r[s.index]}"/></td></tr>
                        </c:if>
                    </c:forEach>
                </table>
            </c:forEach>
        </c:otherwise>
    </c:choose>
</z:devtoolsPage>
