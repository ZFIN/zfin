import * as React from 'react';
import { QueryClientProvider } from '@tanstack/react-query';
import { queryClient } from '../queryClient';
import { useLineSubmission } from '../api/queries';
import { LineSubmissionDTO } from '../api/types';
import { emptyStatusPayload, fetchStatusPayload, type StatusPayload } from '../statusPayload';
import { SubmissionWorkspace } from './SubmissionWorkspace';

export type LineSubmissionEditProps = {
    // From data-submission-id on the JSP mount. Empty string for /new.
    submissionId?: string;
};

export default function LineSubmissionEdit(props: LineSubmissionEditProps) {
    return (
        <QueryClientProvider client={queryClient}>
            <LineSubmissionEditInner {...props} />
        </QueryClientProvider>
    );
}

function LineSubmissionEditInner({ submissionId }: LineSubmissionEditProps) {
    const initialId = submissionId && submissionId.length > 0 ? submissionId : null;
    const [createdSubmission, setCreatedSubmission] =
        React.useState<LineSubmissionDTO | null>(null);

    const effectiveId = createdSubmission?.zdbID ?? initialId;
    const query = useLineSubmission(effectiveId);

    // Status badges. The page starts with no submission, so there is no status
    // to embed; once the first save creates the row, the status is fetched and
    // refreshed after every save and comment, as on the submission page.
    // Without this the badges only appeared after leaving the page and coming
    // back through the dashboard.
    //
    // The id is kept in a ref because SchemaForm calls refetchStatus from the
    // same autosave that creates the row, before a re-render could hand it a
    // new callback.
    const idRef = React.useRef<string | null>(initialId);
    const [payload, setPayload] = React.useState<StatusPayload>(emptyStatusPayload);
    const refetchStatus = React.useCallback(() => {
        const id = idRef.current;
        if (!id) {return;}
        fetchStatusPayload(id)
            .then((p: StatusPayload) => setPayload(p))
            .catch((e) => console.error('Status refetch failed', e));
    }, []);
    const handleCreated = React.useCallback((created: LineSubmissionDTO) => {
        idRef.current = created.zdbID;
        setCreatedSubmission(created);
    }, []);
    React.useEffect(() => {
        if (initialId) {refetchStatus();}
    }, [initialId, refetchStatus]);

    // Only show the loading state when we have nothing to render yet. After
    // first save the create mutation seeds the cache, so any post-create GET
    // is a hit and we never unmount the form mid-autosave.
    if (effectiveId && !createdSubmission && query.isLoading) {
        return <p className='text-muted'>Loading submission…</p>;
    }
    if (effectiveId && query.isError) {
        return (
            <div className='alert alert-danger'>
                Failed to load submission: {(query.error as Error)?.message ?? 'unknown error'}
            </div>
        );
    }

    const submission = query.data ?? createdSubmission ?? null;

    // Same body as the submission page: once the row exists this shows its
    // header, status bar and history panel, and keeps the nav and title in
    // step, without remounting the form.
    return (
        <SubmissionWorkspace
            submission={submission}
            payload={payload}
            refetchStatus={refetchStatus}
            onCreated={handleCreated}
        />
    );
}
