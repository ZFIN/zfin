import * as React from 'react';
import { SchemaForm } from '../schemaForm/SchemaForm';
import { StatusOverviewBar } from '../components/StatusOverviewBar';
import { LineSubmissionHeader } from '../components/LineSubmissionHeader';
import { ChangeHistoryPanel } from '../components/ChangeHistoryPanel';
import { StatusRefetchContext } from '../statusRefetchContext';
import { StatusPayloadContext } from '../statusPayloadContext';
import { HistoryFocusContext, type HistoryFocus } from '../historyFocusContext';
import type { StatusPayload } from '../statusPayload';
import type { LineSubmissionDTO } from '../api/types';
import { syncMutationNav, syncSubmissionTitle } from '../pageChrome';

type Props = {
    /** Null on a new submission until its first save creates the row. */
    submission: LineSubmissionDTO | null;
    payload: StatusPayload;
    refetchStatus: () => void;
    onCreated?: (created: LineSubmissionDTO) => void;
};

/**
 * The submission page's body: identity header, section-status bar, the form,
 * and the Change History panel, plus the server-rendered nav and title kept in
 * step. Shared by the submission page and the new-submission page, so a new
 * submission looks the same as an existing one as soon as its row exists
 * (ZFIN-10673).
 *
 * <p>The form stays at the same place in the tree whether or not the header
 * and history panel are shown, so creating the row on the first autosave does
 * not remount it.
 */
export function SubmissionWorkspace({ submission, payload, refetchStatus, onCreated }: Props) {
    // Right-panel focus dispatched by FieldHistory icon clicks. Until the
    // user clicks one, the panel stays empty.
    const [historyFocus, setHistoryFocus] = React.useState<HistoryFocus>(null);
    const historyCtx = React.useMemo(
        () => ({ focus: historyFocus, setFocus: setHistoryFocus }),
        [historyFocus],
    );

    // The JSP renders the nav and title; follow saves, comments and new rows.
    React.useEffect(() => {
        syncMutationNav(payload.mutationNav);
    }, [payload]);
    React.useEffect(() => {
        syncSubmissionTitle(submission);
    }, [submission?.zdbID, submission?.name]);

    const submissionId = submission?.zdbID ?? null;
    return (
        <StatusRefetchContext.Provider value={refetchStatus}>
            <StatusPayloadContext.Provider value={payload}>
                <HistoryFocusContext.Provider value={historyCtx}>
                    {submission && submissionId && (
                        <>
                            <LineSubmissionHeader submission={submission}/>
                            <StatusOverviewBar
                                submission={submission}
                                sectionStatus={payload.sectionStatus}
                            />
                        </>
                    )}
                    {/* Two-column layout: the editable form on the left/center,
                    Change History panel pinned to the right. The right column
                    is fixed-width; the left column flexes to fill the rest so
                    the existing renderers don't reflow. */}
                    <div className='d-flex' style={{ gap: '1rem', alignItems: 'flex-start' }}>
                        <div style={{ flex: '1 1 auto', minWidth: 0 }}>
                            <SchemaForm
                                submission={submission}
                                onCreated={onCreated}
                                mode='edit'
                                fieldStatus={payload.fieldStatus}
                                sectionStatus={payload.sectionStatus}
                                mutationFieldStatus={payload.mutationFieldStatus}
                                mutationSectionStatus={payload.mutationSectionStatus}
                                mutationOverallStatus={payload.mutationOverallStatus}
                                geneFieldStatus={payload.geneFieldStatus}
                                geneSectionStatus={payload.geneSectionStatus}
                                lesionFieldStatus={payload.lesionFieldStatus}
                                lesionSectionStatus={payload.lesionSectionStatus}
                                assayFieldStatus={payload.assayFieldStatus}
                                assaySectionStatus={payload.assaySectionStatus}
                                phenotypeFieldStatus={payload.phenotypeFieldStatus}
                                phenotypeSectionStatus={payload.phenotypeSectionStatus}
                            />
                        </div>
                        {submissionId && (
                            <div style={{ flex: '0 0 22rem' }}>
                                <ChangeHistoryPanel
                                    submissionId={submissionId}
                                    fieldSectionMap={payload.fieldSectionMap ?? {}}
                                />
                            </div>
                        )}
                    </div>
                </HistoryFocusContext.Provider>
            </StatusPayloadContext.Provider>
        </StatusRefetchContext.Provider>
    );
}
