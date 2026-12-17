import * as React from 'react';
import { QueryClientProvider } from '@tanstack/react-query';
import { queryClient } from '../queryClient';
import { useLineSubmission } from '../api/queries';
import { emptyStatusPayload, fetchStatusPayload, type StatusPayload } from '../statusPayload';
import { SubmissionWorkspace } from './SubmissionWorkspace';

/**
 * The line submission page (ZFIN-10543): the former read-only detail page and
 * the edit page merged into one. Fields are edited in place with autosave,
 * next to the status badges, history and comment icons the detail page had,
 * and each mutation is a collapsible card with its editor inside. /edit and
 * /mutation/{id}/edit redirect here.
 */
export type LineSubmissionDetailProps = {
    submissionId: string;
    // The JSP serializes the status + audit maps that ZircDashboardController
    // already computes for the existing detail page into a script block; we
    // pull them off the DOM here instead of re-fetching, so the React detail
    // page renders in one round-trip without a new endpoint.
    statusPayloadElementId?: string;
};


export default function LineSubmissionDetail(props: LineSubmissionDetailProps) {
    return (
        <QueryClientProvider client={queryClient}>
            <LineSubmissionDetailInner {...props}/>
        </QueryClientProvider>
    );
}

function LineSubmissionDetailInner({
    submissionId,
    statusPayloadElementId = 'ls-detail-status-payload',
}: LineSubmissionDetailProps) {
    const initialPayload = React.useMemo<StatusPayload>(() => {
        const el = document.getElementById(statusPayloadElementId);
        const empty = emptyStatusPayload();
        if (!el || !el.textContent) {return empty;}
        try {
            return JSON.parse(el.textContent) as StatusPayload;
        } catch (e) {
            console.error('Failed to parse status payload', e);
            return empty;
        }
    }, [statusPayloadElementId]);

    // Reactive copy so a save or a comment change can refresh the badges in
    // place.
    const [payload, setPayload] = React.useState<StatusPayload>(initialPayload);

    // Re-pull the server-computed status (incl. the open-comment IN_PROGRESS
    // overlay + section/overall rollups) without a full page reload. Called
    // after every autosave and after a comment is posted or closed. The
    // status endpoint lives under /action/zirc (not the /action/api/zirc api
    // client base), so we fetch it directly.
    const refetchStatus = React.useCallback(() => {
        if (!submissionId) {return;}
        fetchStatusPayload(submissionId)
            .then((p: StatusPayload) => setPayload(p))
            .catch((e) => console.error('Status refetch failed', e));
    }, [submissionId]);

    const query = useLineSubmission(submissionId);
    if (query.isLoading) {return <p className='text-muted'>Loading submission…</p>;}
    if (query.isError) {
        return (
            <div className='alert alert-danger'>
                Failed to load submission: {(query.error as Error)?.message ?? 'unknown error'}
            </div>
        );
    }
    return (
        <SubmissionWorkspace
            submission={query.data ?? null}
            payload={payload}
            refetchStatus={refetchStatus}
        />
    );
}
