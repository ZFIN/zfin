package org.zfin.gwt.curation.ui.feature;

import com.google.gwt.event.dom.client.BlurEvent;
import com.google.gwt.event.dom.client.BlurHandler;
import com.google.gwt.user.client.Window;
import org.zfin.gwt.curation.event.DirtyValueEvent;
import org.zfin.gwt.root.dto.FeatureGenomeMutationDetailChangeDTO;
import org.zfin.gwt.root.dto.MutationDetailDnaChangeDTO;
import org.zfin.gwt.root.dto.MutationDetailProteinChangeDTO;
import org.zfin.gwt.root.dto.MutationDetailTranscriptChangeDTO;
import org.zfin.gwt.root.ui.IsDirtyWidget;
import org.zfin.gwt.root.util.AppUtils;
import org.zfin.gwt.root.util.BooleanCollector;

import java.util.Set;

public class EditMutationDetailPresenter extends MutationDetailPresenter {

    public EditMutationDetailPresenter(FeatureEditView editView) {
        super(editView);
        view.getMutationDetailDnaView().zfinAccessionBox.getPresenter().addBlurHandler(new BlurHandler() {
            @Override
            public void onBlur(BlurEvent blurEvent) {
                handleDirty();
            }
        });
        view.getMutationDetailProteinView().zfinAccessionBox.getPresenter().addBlurHandler(new BlurHandler() {
            @Override
            public void onBlur(BlurEvent blurEvent) {
                handleDirty();
            }
        });
    }

    // for the edit feature section
    public boolean isDirty() {
        return isDirty(view, dto.getFgmdChangeDTO(), dto.getDnaChangeDTO(), dto.getProteinChangeDTO(),
                dto.getTranscriptChangeDTOSet(), dtoSet);
    }

    /**
     * Compares the mutation detail widgets with the saved values and marks each widget dirty or clean.
     * Used for the feature itself and for each variant of a Complex feature (ZFIN-10623).
     *
     * @param savedTranscripts   the saved transcript consequences
     * @param currentTranscripts the transcript consequences shown
     */
    static boolean isDirty(MutationDetailWidgets view, FeatureGenomeMutationDetailChangeDTO fgmdChangeDTO,
                           MutationDetailDnaChangeDTO dnaChangeDTO, MutationDetailProteinChangeDTO proteinChangeDTO,
                           Set<MutationDetailTranscriptChangeDTO> savedTranscripts,
                           Set<MutationDetailTranscriptChangeDTO> currentTranscripts) {

        BooleanCollector col = new BooleanCollector(true);
        GenomicMutationDetailView genMutView = view.getGenomicMutationDetailView();
        if (fgmdChangeDTO == null) {
            for (IsDirtyWidget widget : genMutView.getValueFields())
                col.addBoolean(widget.isDirty(null));

        } else {

            col.addBoolean(genMutView.seqVariant.isDirty(fgmdChangeDTO.getFgmdSeqVar()));
        }

        MutationDetailDNAView mutationDetailDnaView = view.getMutationDetailDnaView();

        if (dnaChangeDTO == null) {
            for (IsDirtyWidget widget : mutationDetailDnaView.getValueFields())
                col.addBoolean(widget.isDirty(null));

        } else {
            col.addBoolean(mutationDetailDnaView.localizationTerm.isDirty(dnaChangeDTO.getLocalizationTermOboID()));
            col.addBoolean(mutationDetailDnaView.nucleotideChangeList.isDirty(dnaChangeDTO.getChangeTermOboId()));
            col.addBoolean(mutationDetailDnaView.plusBasePair.isDirty(dnaChangeDTO.getNumberAddedBasePair()));
            col.addBoolean(mutationDetailDnaView.minusBasePair.isDirty(dnaChangeDTO.getNumberRemovedBasePair()));
            /*col.addBoolean(mutationDetailDnaView.insertedSequence.isDirty(dnaChangeDTO.getInsertedSequence()));
            col.addBoolean(mutationDetailDnaView.deletedSequence.isDirty(dnaChangeDTO.getDeletedSequence()));*/
            col.addBoolean(mutationDetailDnaView.positionStart.isDirty(dnaChangeDTO.getPositionStart()));
            col.addBoolean(mutationDetailDnaView.positionEnd.isDirty(dnaChangeDTO.getPositionEnd()));
            col.addBoolean(mutationDetailDnaView.exonNumber.isDirty(dnaChangeDTO.getExonNumber()));
            col.addBoolean(mutationDetailDnaView.intronNumber.isDirty(dnaChangeDTO.getIntronNumber()));
            col.addBoolean(mutationDetailDnaView.zfinAccessionBox.getAccessionNumber().isDirty(dnaChangeDTO.getSequenceReferenceAccessionNumber()));
        }
        MutationDetailProteinView mutationDetailProteinView = view.getMutationDetailProteinView();
        if (proteinChangeDTO == null) {
            for (IsDirtyWidget widget : mutationDetailProteinView.getValueFields())
                col.addBoolean(widget.isDirty(null));

        } else {
            col.addBoolean(mutationDetailProteinView.proteinTermList.isDirty(proteinChangeDTO.getConsequenceTermOboID()));
            col.addBoolean(mutationDetailProteinView.proteinMutatedTerm.isDirty(proteinChangeDTO.getMutantAATermOboID()));
            col.addBoolean(mutationDetailProteinView.proteinWTTermList.isDirty(proteinChangeDTO.getWildtypeAATermOboID()));
            col.addBoolean(mutationDetailProteinView.plusAminoAcid.isDirty(proteinChangeDTO.getNumberAddedAminoAcid()));
            col.addBoolean(mutationDetailProteinView.minusAminoAcid.isDirty(proteinChangeDTO.getNumberRemovedAminoAcid()));
            col.addBoolean(mutationDetailProteinView.positionStart.isDirty(proteinChangeDTO.getPositionStart()));
            col.addBoolean(mutationDetailProteinView.positionEnd.isDirty(proteinChangeDTO.getPositionEnd()));
            col.addBoolean(mutationDetailProteinView.zfinAccessionBox.getAccessionNumber().isDirty(proteinChangeDTO.getSequenceReferenceAccessionNumber()));
        }


        if (savedTranscripts == null || savedTranscripts.isEmpty()) {
            // check if there are any transcript records created
            col.addBoolean(currentTranscripts != null && !currentTranscripts.isEmpty());
        } else {
            if (currentTranscripts != null) {
                for (MutationDetailTranscriptChangeDTO detailDto : currentTranscripts) {
                    col.addBoolean(!savedTranscripts.contains(detailDto));
                }
                for (MutationDetailTranscriptChangeDTO detailDto : savedTranscripts) {
                    col.addBoolean(!currentTranscripts.contains(detailDto));
                }
            }
        }
        return col.arrivedValue();
    }

    public void handleDirty() {
        // notify upper view / presenter logic about dirty or un-dirtied fields.
        DirtyValueEvent event = new DirtyValueEvent();
        event.setDirty(isDirty());
        AppUtils.EVENT_BUS.fireEvent(event);
    }


}
