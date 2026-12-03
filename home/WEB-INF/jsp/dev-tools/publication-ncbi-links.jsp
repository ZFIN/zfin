<%@ include file="/WEB-INF/jsp-include/tag-import.jsp" %>

<z:devtoolsPage title="Publication NCBI Links">
    <div class="container-fluid" style="margin: 20px;">
        <h2>NCBI Gene and RefSeq Accessions Attributed to a Publication</h2>

        <c:choose>
            <c:when test="${empty publications}">
                <p>No publication has NCBI Gene or RefSeq accessions attributed to it.</p>
            </c:when>
            <c:otherwise>
                <form method="get" class="form-inline mb-3">
                    <label for="pubID" class="mr-2">Publication</label>
                    <select name="pubID" id="pubID" class="form-control" onchange="this.form.submit()">
                        <option value="">Select a publication</option>
                        <c:forEach var="pub" items="${publications}">
                            <option value="${pub.zdbID()}" ${pub.zdbID() eq selectedPubID ? 'selected' : ''}>
                                <c:out value="${pub.zdbID()} - ${pub.title()}"/>
                                (<fmt:formatNumber value="${pub.linkCount()}"/> links)
                            </option>
                        </c:forEach>
                    </select>
                </form>

                <c:if test="${not empty selectedPubID}">
                    <div class="__react-root" id="PublicationNcbiLinkTable__0"
                         data-url="/action/devtool/publication-ncbi-links/${selectedPubID}/data"
                    ></div>
                </c:if>
            </c:otherwise>
        </c:choose>
    </div>
    <script src="${zfn:getAssetPath("react.js")}"></script>
</z:devtoolsPage>
