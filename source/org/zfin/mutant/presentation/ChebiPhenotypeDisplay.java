package org.zfin.mutant.presentation;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonView;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.BatchSize;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.zfin.expression.Experiment;
import org.zfin.expression.ExperimentCondition;
import org.zfin.expression.Figure;
import org.zfin.framework.api.View;
import org.zfin.mutant.Fish;
import org.zfin.mutant.PhenotypeStatementWarehouse;
import org.zfin.ontology.GenericTerm;
import org.zfin.publication.Publication;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

/**
 * class to retrieve chebi term page - phenotype
 */
@Setter
@Getter
@Entity
@Table(schema = "ui", name = "chebi_phenotype_display")
public class ChebiPhenotypeDisplay {

    @Id
    @JsonView(View.API.class)
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "cpd_id", nullable = false)
    private long id;

    @JsonView(View.API.class)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cpd_fish_zdb_id")
    private Fish fish;
    @JsonView(View.API.class)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cpd_fig_zdb_id")
    private Figure figure;
    @JsonView(View.API.class)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cpd_pub_zdb_id")
    private Publication publication;
    @JsonView(View.API.class)
    @ManyToMany(fetch = FetchType.LAZY)
    @BatchSize(size = 100)
    @JoinTable(schema = "ui", name = "chebi_phenotype_warehouse_association",
        joinColumns = {@JoinColumn(name = "cpwa_phenotype_id", nullable = false, updatable = false, insertable = false)},
        inverseJoinColumns = {@JoinColumn(name = "cpwa_phenotype_warehouse_id", nullable = false, updatable = false, insertable = false)})
    private List<PhenotypeStatementWarehouse> phenotypeStatements;
    @JsonView(View.API.class)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cpd_exp_zdb_id")
    private Experiment experiment;

    @JsonView(View.API.class)
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "cpd_term_zdb_id")
    private GenericTerm term;

    @JsonView(View.API.class)
    @Column(name = "cpd_fig_count")
    private int numberOfFigs;

    @JsonView(View.API.class)
    @JsonProperty("imgInFigure")
    @Column(name = "cpd_has_images")
    private Boolean hasImages;

    @JsonView(View.API.class)
    @JsonProperty("hasChebiInPhenotype")
    @Column(name = "cpd_has_chebi_in_phenotype")
    private Boolean hasChebiInPhenotype;

    @JsonView(View.API.class)
    @Column(name = "cpd_pub_count")
    private int numberOfPubs;

    @Column(name = "cpd_fish_search")
    private String fishSearch;

    @Column(name = "cpd_phenotype_search")
    private String phenotypeStatementSearch;

    @Column(name = "cpd_condition_search")
    private String conditionSearch;

    @Column(name = "cpd_gene_search")
    private String geneSymbolSearch;

    @Column(name = "cpd_is_multi_chebi_condition")
    private boolean multiChebiCondition;

    @JsonView(View.API.class)
    @Column(name = "cpd_ameliorated_exacerbated_phenotype_search")
    private String amelioratedExacerbatedPhenoSearch;

    @JsonView(View.API.class)
    @Column(name = "cpd_exp_condition_chebi_search")
    private String expConditionChebiSearch;

    @Column(name = "cpd_ancestor_term_ids", columnDefinition = "text[]")
    @JdbcTypeCode(SqlTypes.ARRAY)
    private String[] ancestorTermIds;

    @Transient
    private boolean includeSubstructures;

    public ChebiPhenotypeDisplay() {
    }

    /**
     * A detached-from-the-session copy for display: the page changes the statement list (one per
     * display name, filtered), and doing that on the managed entity made Hibernate rewrite
     * ui.chebi_phenotype_warehouse_association when the request committed (ZFIN-10368).
     * The copy is a new transient object that no managed entity refers to, so nothing is persisted.
     */
    public ChebiPhenotypeDisplay copyForDisplay(List<PhenotypeStatementWarehouse> displayedStatements) {
        ChebiPhenotypeDisplay copy = new ChebiPhenotypeDisplay(fish, term);
        copy.id = id;
        copy.figure = figure;
        copy.publication = publication;
        copy.phenotypeStatements = displayedStatements;
        copy.experiment = experiment;
        copy.numberOfFigs = numberOfFigs;
        copy.hasImages = hasImages;
        copy.hasChebiInPhenotype = hasChebiInPhenotype;
        copy.numberOfPubs = numberOfPubs;
        copy.fishSearch = fishSearch;
        copy.phenotypeStatementSearch = phenotypeStatementSearch;
        copy.conditionSearch = conditionSearch;
        copy.geneSymbolSearch = geneSymbolSearch;
        copy.multiChebiCondition = multiChebiCondition;
        copy.amelioratedExacerbatedPhenoSearch = amelioratedExacerbatedPhenoSearch;
        copy.expConditionChebiSearch = expConditionChebiSearch;
        copy.ancestorTermIds = ancestorTermIds;
        copy.includeSubstructures = includeSubstructures;
        return copy;
    }

    public ChebiPhenotypeDisplay(Fish fish, GenericTerm term) {
        this.fish = fish;
        this.term = term;
    }

    public Fish getFish() {
        return fish;
    }

    @JsonView(View.API.class)
    public Set<GenericTerm> getAllChebiTerms() {
        Set<GenericTerm> allTerms = new TreeSet<>();
        allTerms.add(term);
        if (!hasChebiInPhenotype) {
            allTerms.addAll(experiment.getExperimentConditions()
                .stream()
                .map(ExperimentCondition::getChebiTerm)
                .filter(Objects::nonNull)
                .sorted()
                .toList());
        }
        return allTerms;
    }

    public void setAllChebiTerms(Set<GenericTerm> terms) {
    }
}
