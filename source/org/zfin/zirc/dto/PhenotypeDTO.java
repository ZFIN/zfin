package org.zfin.zirc.dto;

import jakarta.validation.constraints.NotNull;
import org.zfin.zirc.entity.Phenotype;
import org.zfin.zirc.entity.PhenotypeFile;
import org.zfin.zirc.entity.YesNoUnknown;

import java.util.Comparator;
import java.util.List;

/**
 * Full per-phenotype payload returned by GET /api/zirc/phenotypes/{id}.
 *
 * <p>{@code segregation} and {@code type} are single-valued scalar
 * {@code text} columns (one inheritance pattern / one phenotype type per
 * phenotype). {@code stage} is a server-side display string derived
 * from {@code hpfStart} in the legacy code path; in the schema-driven
 * editor it's currently a write-through field (TODO: re-derive on
 * hpfStart change once the STAGE lookup is wired in).
 */
public record PhenotypeDTO(
        @NotNull Long id,
        @NotNull Long mutationId,
        @NotNull Integer sortOrder,
        String description,
        // Timing
        Integer hpfStart,
        Integer hpfEnd,
        // hpf, dpf or mpf: the unit the window was entered in (ZFIN-10671)
        String timeUnit,
        String stage,
        // Image permissions
        Boolean zfinImagePermission,
        Boolean zircImagePermission,
        // Non-Mendelian segregation
        Double nonMendelianPercentage,
        String nonMendelianComment,
        // Single-valued scalar text columns
        String segregation,
        String type,
        // Background dependence (ZFIN-10449). Yes / No / Unknown (ZFIN-10617);
        // null is "unanswered", distinct from an explicit answer.
        YesNoUnknown backgroundDependent,
        String backgroundComment,
        // Lethality (ZFIN-10672), per phenotype; moved here from MutationDTO.
        YesNoUnknown homozygousLethal,
        String lethalityStageTypical,
        String lethalitySpecificTimepoint,
        String lethalityWindowStart,
        String lethalityWindowEnd,
        String lethalityAdditionalInfo,
        // Phenotype images (ZFIN-10449) — summary rows; the bytes come from
        // GET /api/zirc/phenotypes/attachments/{id}/content
        List<PhenotypeFileDTO> attachments) {

    public static PhenotypeDTO of(Phenotype p) {
        List<PhenotypeFileDTO> files = p.getFiles() == null ? List.of() :
                p.getFiles().stream()
                        .sorted(Comparator.comparing(
                                PhenotypeFile::getUploadedAt,
                                Comparator.nullsLast(Comparator.naturalOrder())))
                        .map(PhenotypeFileDTO::of)
                        .toList();
        return new PhenotypeDTO(
                p.getId(),
                p.getMutation() == null ? null : p.getMutation().getId(),
                p.getSortOrder(),
                p.getDescription(),
                p.getHpfStart(),
                p.getHpfEnd(),
                p.getTimeUnit(),
                p.getStage(),
                p.getZfinImagePermission(),
                p.getZircImagePermission(),
                p.getNonMendelianPercentage(),
                p.getNonMendelianComment(),
                p.getSegregation(),
                p.getType(),
                p.getBackgroundDependent(),
                p.getBackgroundComment(),
                p.getHomozygousLethal(),
                p.getLethalityStageTypical(),
                p.getLethalitySpecificTimepoint(),
                p.getLethalityWindowStart(),
                p.getLethalityWindowEnd(),
                p.getLethalityAdditionalInfo(),
                files);
    }
}
