package org.zfin.zirc.entity;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.Setter;
import org.hibernate.annotations.DynamicUpdate;

import java.io.Serializable;
import java.util.HashSet;
import java.util.Set;

/**
 * Per-mutation phenotype description. {@code p_segregation} and {@code p_type} are
 * single-valued scalar {@code text} columns — one inheritance pattern and one
 * phenotype type per phenotype, edited via single-select dropdowns.
 */
@Entity(name = "ZircPhenotype")
@Table(schema = "zirc", name = "phenotype")
@DynamicUpdate
@Getter
@Setter
public class Phenotype implements Serializable {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    @Column(name = "p_id", updatable = false, nullable = false)
    private Long id;

    @JsonIgnore
    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "p_mutation_id", referencedColumnName = "m_id", nullable = false)
    private Mutation mutation;

    @Column(name = "p_sort_order", nullable = false)
    private Integer sortOrder;

    @Column(name = "p_description")
    private String description;

    @Column(name = "p_hpf_start")
    private Integer hpfStart;

    @Column(name = "p_hpf_end")
    private Integer hpfEnd;

    // The unit the window was entered in: hpf, dpf or mpf (ZFIN-10671). The values
    // stay in hours; this only says how to show them. Null on rows saved before.
    @Column(name = "p_time_unit")
    private String timeUnit;

    // Server-managed cache: derived from hpfStart via the STAGE lookup
    // on each save. Clients render it read-only.
    @Column(name = "p_stage")
    private String stage;

    @Column(name = "p_zfin_image_permission")
    private Boolean zfinImagePermission;

    @Column(name = "p_zirc_image_permission")
    private Boolean zircImagePermission;

    @Column(name = "p_non_mendelian_percentage")
    private Double nonMendelianPercentage;

    @Column(name = "p_non_mendelian_comment")
    private String nonMendelianComment;

    @Column(name = "p_segregation")
    private String segregation;

    @Column(name = "p_type")
    private String type;

    /**
     * Nullable on purpose (ZFIN-10449): NULL means unanswered, which the
     * status badge must distinguish from an explicit "no".
     */
    @Column(name = "p_background_dependent")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Boolean backgroundDependent;

    /**
     * Set only alongside a NULL {@link #backgroundDependent} (DB CHECK constraint).
     * Read and written through {@link #getBackgroundDependent()} / {@link #setBackgroundDependent}
     * so the pair cannot drift apart.
     */
    @Column(name = "p_background_dependent_unknown", nullable = false)
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean backgroundDependentUnknown;

    /** Only shown by the form when {@link #backgroundDependent} is true. */
    @Column(name = "p_background_comment")
    private String backgroundComment;

    /*
     * Lethality (ZFIN-10672), recorded per phenotype: a line can die at a
     * different stage depending on the phenotype (zygotic vs maternal-zygotic).
     * Moved here from Mutation. NULL means unanswered, as for backgroundDependent.
     */
    @Column(name = "p_homozygous_lethal")
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private Boolean homozygousLethal;

    /**
     * Set only alongside a NULL {@link #homozygousLethal} (DB CHECK constraint).
     * Read and written through {@link #getHomozygousLethal()} / {@link #setHomozygousLethal}
     * so the pair cannot drift apart.
     */
    @Column(name = "p_homozygous_lethal_unknown", nullable = false)
    @Getter(AccessLevel.NONE)
    @Setter(AccessLevel.NONE)
    private boolean homozygousLethalUnknown;

    @Column(name = "p_lethality_stage_typical")
    private String lethalityStageTypical;

    @Column(name = "p_lethality_specific_timepoint")
    private String lethalitySpecificTimepoint;

    @Column(name = "p_lethality_window_start")
    private String lethalityWindowStart;

    @Column(name = "p_lethality_window_end")
    private String lethalityWindowEnd;

    @Column(name = "p_lethality_additional_info")
    private String lethalityAdditionalInfo;

    /**
     * Uploaded phenotype images (ZFIN-10449). Mirrors the assay mapping:
     * cascade + orphanRemoval so deleting a phenotype takes its file rows with
     * it, ordered by upload time so the form lists them oldest-first.
     */
    @JsonIgnore
    @OneToMany(mappedBy = "phenotype",
            cascade = CascadeType.ALL,
            orphanRemoval = true,
            fetch = FetchType.LAZY)
    @OrderBy("uploadedAt")
    private Set<PhenotypeFile> files = new HashSet<>();

    /** Is the phenotype background dependent: yes / no / unknown, or {@code null} when unanswered (ZFIN-10617). */
    public YesNoUnknown getBackgroundDependent() {
        return YesNoUnknown.fromColumns(backgroundDependent, backgroundDependentUnknown);
    }

    public void setBackgroundDependent(YesNoUnknown answer) {
        this.backgroundDependent = answer == null ? null : answer.asBoolean();
        this.backgroundDependentUnknown = answer == YesNoUnknown.UNKNOWN;
    }

    /** Homozygous lethal: yes / no / unknown, or {@code null} when unanswered (ZFIN-10617, ZFIN-10672). */
    public YesNoUnknown getHomozygousLethal() {
        return YesNoUnknown.fromColumns(homozygousLethal, homozygousLethalUnknown);
    }

    public void setHomozygousLethal(YesNoUnknown answer) {
        this.homozygousLethal = answer == null ? null : answer.asBoolean();
        this.homozygousLethalUnknown = answer == YesNoUnknown.UNKNOWN;
    }
}
