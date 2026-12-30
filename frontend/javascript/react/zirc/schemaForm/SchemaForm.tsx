import * as React from 'react';
import { useQuery, useQueryClient } from '@tanstack/react-query';
import { JsonForms } from '@jsonforms/react';
import type { JsonSchema, UISchemaElement } from '@jsonforms/core';
import { api } from '../api/client';
import { LineSubmissionDTO } from '../api/types';
import { diffLeaves } from '../api/formHelpers';
import { lineSubmissionKey, useCreateLineSubmission } from '../api/queries';
import { SaveStatusBadge, SaveStatus } from '../components/SaveStatusBadge';
import { sectionRendererEntry } from './renderers/SectionRenderer';
import { rowControlRendererEntry } from './renderers/RowControlRenderer';
import { verticalLayoutRendererEntry } from './renderers/VerticalLayoutRenderer';
import { textareaRowRendererEntry } from './renderers/TextareaRowRenderer';
import { yesNoRadioRendererEntry } from './renderers/YesNoRadioRenderer';
import { multipleChoiceWithOtherRendererEntry } from './renderers/MultipleChoiceWithOtherRenderer';
import { selectWithOtherRendererEntry } from './renderers/SelectWithOtherRenderer';
import { mutationsListRendererEntry } from './renderers/MutationsListRenderer';
import { linkedFeaturesListRendererEntry } from './renderers/LinkedFeaturesListRenderer';
import { publicationsListRendererEntry } from './renderers/PublicationsListRenderer';
import type { FieldStatus } from '../components/StatusBadge';
import { StatusRefetchContext } from '../statusRefetchContext';
import { useFlushOnPageHide } from './useFlushOnPageHide';

type FormData = Record<string, unknown>;

type FormSchemaDTO = { schema: JsonSchema; uiSchema: UISchemaElement };

export type FormMode = 'edit' | 'view';

type PerEntityStatus = Record<string, Record<string, FieldStatus>>;

type Props = {
    submission: LineSubmissionDTO | null;
    onCreated?: (s: LineSubmissionDTO) => void;
    mode?: FormMode;
    fieldStatus?: Record<string, FieldStatus>;
    sectionStatus?: Record<string, FieldStatus>;
    /**
     * Per-aggregate field/section status maps, all keyed by entity id (as a
     * string). Threaded through JsonForms config so MutationsListRenderer
     * and the four sibling list renderers can pull the right map per row
     * without re-deriving anything. Server is the single source of truth
     * for status; the client never computes it.
     */
    mutationFieldStatus?: PerEntityStatus;
    mutationSectionStatus?: PerEntityStatus;
    /** Single overall status per mutation id — drives the card-header badge. */
    mutationOverallStatus?: Record<string, FieldStatus>;
    geneFieldStatus?: PerEntityStatus;
    geneSectionStatus?: PerEntityStatus;
    lesionFieldStatus?: PerEntityStatus;
    lesionSectionStatus?: PerEntityStatus;
    assayFieldStatus?: PerEntityStatus;
    assaySectionStatus?: PerEntityStatus;
    phenotypeFieldStatus?: PerEntityStatus;
    phenotypeSectionStatus?: PerEntityStatus;
};

const AUTOSAVE_DEBOUNCE_MS = 800;

// Submission-level registry. Exported so widgetRegistry.test.ts can assert
// every widget the submission uiSchema declares is reachable here — this is
// the one form whose renderer set is not shared with any other page.
export const submissionRenderers = [
    verticalLayoutRendererEntry,
    sectionRendererEntry,
    rowControlRendererEntry,
    textareaRowRendererEntry,
    yesNoRadioRendererEntry,
    multipleChoiceWithOtherRendererEntry,
    selectWithOtherRendererEntry,
    mutationsListRendererEntry,
    linkedFeaturesListRendererEntry,
    publicationsListRendererEntry,
];

// Paths whose changes flow through dedicated endpoints (POST/DELETE), not the
// field-path PATCH. SchemaForm's diff filters these out so an Add/Delete in
// the mutations list doesn't trigger a spurious PATCH /mutations attempt.
const EXTERNALLY_MANAGED_PATHS = new Set<string>(['/mutations', '/linkedFeatures']);

function initialDataFromSubmission(submission: LineSubmissionDTO | null): FormData {
    if (!submission) {
        return {
            name: '',
            previousNames: [],
            acceptance: { reasons: [], reasonsOther: '' },
            mutations: [],
            linkedFeatures: [],
            background: {
                singleAllelic: null,
                maternalBackground: '',
                paternalBackground: '',
                backgroundChangeable: null,
            },
            additionalInfo: {
                unreportedFeaturesDetails: '',
                husbandryInfo: '',
                additionalInfo: '',
                veterinarianName: '',
                veterinarianEmail: '',
                veterinarianAddress: '',
                veterinarianPhone: '',
                technicalTransferName: '',
                technicalTransferEmail: '',
                technicalTransferAddress: '',
                technicalTransferPhone: '',
            },
        };
    }
    return {
        name: submission.name ?? '',
        previousNames: submission.previousNames ?? [],
        acceptance: {
            reasons: submission.reasons ?? [],
            reasonsOther: submission.reasonsOther ?? '',
        },
        mutations: submission.mutations ?? [],
        linkedFeatures: submission.linkedFeatures ?? [],
        background: {
            singleAllelic: submission.singleAllelic,
            maternalBackground: submission.maternalBackground ?? '',
            paternalBackground: submission.paternalBackground ?? '',
            backgroundChangeable: submission.backgroundChangeable,
        },
        additionalInfo: {
            unreportedFeaturesDetails: submission.unreportedFeaturesDetails ?? '',
            husbandryInfo: submission.husbandryInfo ?? '',
            additionalInfo: submission.additionalInfo ?? '',
            veterinarianName: submission.veterinarianName ?? '',
            veterinarianEmail: submission.veterinarianEmail ?? '',
            veterinarianAddress: submission.veterinarianAddress ?? '',
            veterinarianPhone: submission.veterinarianPhone ?? '',
            technicalTransferName: submission.technicalTransferName ?? '',
            technicalTransferEmail: submission.technicalTransferEmail ?? '',
            technicalTransferAddress: submission.technicalTransferAddress ?? '',
            technicalTransferPhone: submission.technicalTransferPhone ?? '',
        },
    };
}

/**
 * Walks two form-data trees and emits one [path, value] entry per leaf that
 * changed. Arrays are treated as leaves (the whole list is sent as one
 * value, since the schema models reasons[] as an atomic chip-list). Path is
 * JSON Pointer (`/acceptance/reasons`).
 */
/**
 * Schema-driven submission form. Server's GET /api/zirc/form-schema returns
 * both the JSON Schema and the JSON Forms uiSchema; this component just
 * dispatches them to JsonForms with our reference-styled renderers, then
 * emits one field-path PATCH per changed leaf when the user pauses typing.
 */
export function SchemaForm({
    submission,
    onCreated,
    mode = 'edit',
    fieldStatus,
    sectionStatus,
    mutationFieldStatus,
    mutationSectionStatus,
    mutationOverallStatus,
    geneFieldStatus,
    geneSectionStatus,
    lesionFieldStatus,
    lesionSectionStatus,
    assayFieldStatus,
    assaySectionStatus,
    phenotypeFieldStatus,
    phenotypeSectionStatus,
}: Props) {
    const readonly = mode === 'view';
    const { data: schemaResponse, isLoading: schemaLoading, isError: schemaError } =
        useQuery<FormSchemaDTO>({
            queryKey: ['zirc', 'form-schema'],
            queryFn: () => api.get<FormSchemaDTO>('/form-schema'),
            staleTime: Infinity,
        });

    // formData stays null until the seed effect has applied. This eliminates
    // the closure-stale window where the autosave's diff could fire PATCHes
    // against fields that hadn't been seeded yet — see
    // memory/project_zirc_schema_form_known_issues.md for the failure mode.
    const [formData, setFormData] = React.useState<FormData | null>(null);
    const submissionIdRef = React.useRef<string | null>(submission?.zdbID ?? null);
    const lastSavedRef = React.useRef<FormData | null>(null);
    const create = useCreateLineSubmission();
    const qc = useQueryClient();
    const refetchStatus = React.useContext(StatusRefetchContext);

    // Seed once per submission identity (null counts as a valid identity —
    // /new gets the empty-defaults shape, an existing submission the server's).
    React.useEffect(() => {
        if (formData !== null) {return;}
        const seed = initialDataFromSubmission(submission);
        setFormData(seed);
        lastSavedRef.current = seed;
    }, [submission?.zdbID, formData]);

    // Mutations live on the server; the React Query cache is authoritative.
    // When the parent refetches (after an Add or Delete) we mirror the new
    // list into the local form data so JsonForms re-renders the section.
    // Other fields stay locally-owned to preserve unsaved keystrokes.
    const mutationsKey = JSON.stringify(submission?.mutations ?? []);
    React.useEffect(() => {
        if (!submission || formData === null) {return;}
        const next = submission.mutations ?? [];
        setFormData((d) => (d == null ? d : { ...d, mutations: next }));
        if (lastSavedRef.current != null) {
            lastSavedRef.current = { ...lastSavedRef.current, mutations: next };
        }
    }, [mutationsKey]);

    // Same mirror pattern for linkedFeatures — Add/Delete/PATCH go through
    // their own endpoints; the React Query refetch is authoritative.
    const linkedFeaturesKey = JSON.stringify(submission?.linkedFeatures ?? []);
    React.useEffect(() => {
        if (!submission || formData === null) {return;}
        const next = submission.linkedFeatures ?? [];
        setFormData((d) => (d == null ? d : { ...d, linkedFeatures: next }));
        if (lastSavedRef.current != null) {
            lastSavedRef.current = { ...lastSavedRef.current, linkedFeatures: next };
        }
    }, [linkedFeaturesKey]);

    const [status, setStatus] = React.useState<SaveStatus>('idle');
    const [errorMessage, setErrorMessage] = React.useState<string | null>(null);

    const formDataKey = formData == null ? 'null' : JSON.stringify(formData);

    // Same page-leave flush as useAutosavedSchemaForm (ZFIN-10670): an edit
    // made just before Logout would otherwise die with the debounce timer.
    // Only for a submission that already exists: creating the row needs a
    // round trip the departing page can't wait for, and a brand-new form
    // with nothing saved yet has nothing of the curator's to lose but that.
    const formDataRef = React.useRef(formData);
    formDataRef.current = formData;
    useFlushOnPageHide(() => {
        const id = submissionIdRef.current;
        const data = formDataRef.current;
        const savedRef = lastSavedRef.current;
        if (readonly || !id || data == null || savedRef == null) {return;}
        const changes = diffLeaves(savedRef, data)
            .filter(([path]) => !EXTERNALLY_MANAGED_PATHS.has(path));
        if (changes.length === 0) {return;}
        lastSavedRef.current = data;
        for (const [path, value] of changes) {
            api.patch(`/line-submissions/${id}`, { path, value }, { keepalive: true })
                .catch(() => {});
        }
    });

    React.useEffect(() => {
        // No autosave until the seed has applied.
        if (formData == null || lastSavedRef.current == null) {return;}
        // View mode is a pure value -> DOM projection; no PATCH path.
        if (readonly) {return;}

        const handle = window.setTimeout(async () => {
            const changes = diffLeaves(lastSavedRef.current, formData)
                .filter(([path]) => !EXTERNALLY_MANAGED_PATHS.has(path));
            if (changes.length === 0) {return;}

            setStatus('saving');
            setErrorMessage(null);
            try {
                let id = submissionIdRef.current;
                if (!id) {
                    const created = await create.mutateAsync();
                    submissionIdRef.current = created.zdbID;
                    id = created.zdbID;
                    onCreated?.(created);
                    window.history.replaceState(
                        {},
                        '',
                        `/action/zirc/line-submission/${id}`,
                    );
                }
                for (const [path, value] of changes) {
                    await api.patch<LineSubmissionDTO>(
                        `/line-submissions/${id}`,
                        { path, value },
                    );
                }
                lastSavedRef.current = formData;
                setStatus('saved');
                // On the merged page a save can move a status badge, adds an
                // audit row behind a history icon, and may change what the
                // header shows (line name). Refresh all three; the refetched
                // submission only overwrites the server-managed lists here.
                qc.invalidateQueries({ queryKey: lineSubmissionKey(id) });
                qc.invalidateQueries({ queryKey: ['zirc', 'audit'] });
                refetchStatus();
            } catch (e: unknown) {
                setStatus('error');
                setErrorMessage(e instanceof Error ? e.message : 'Save failed');
            }
        }, AUTOSAVE_DEBOUNCE_MS);

        return () => window.clearTimeout(handle);
    }, [formDataKey]);

    if (schemaLoading) {return <p className='text-muted'>Loading form schema…</p>;}
    if (schemaError || !schemaResponse) {
        return <div className='alert alert-danger'>Failed to load form schema.</div>;
    }
    if (formData == null) {
        return <p className='text-muted'>Loading…</p>;
    }

    return (
        <div>
            {!readonly && (
                <div className='d-flex justify-content-end mb-1'>
                    <SaveStatusBadge status={status} message={errorMessage} />
                </div>
            )}
            <JsonForms
                schema={schemaResponse.schema}
                uischema={schemaResponse.uiSchema}
                data={formData}
                renderers={submissionRenderers}
                cells={[]}
                readonly={readonly}
                config={{
                    submissionId: submissionIdRef.current ?? submission?.zdbID,
                    mutations: submission?.mutations ?? [],
                    mode,
                    readonly,
                    fieldStatus: fieldStatus ?? {},
                    sectionStatus: sectionStatus ?? {},
                    mutationFieldStatus:    mutationFieldStatus    ?? {},
                    mutationSectionStatus:  mutationSectionStatus  ?? {},
                    mutationOverallStatus:  mutationOverallStatus  ?? {},
                    geneFieldStatus:        geneFieldStatus        ?? {},
                    geneSectionStatus:      geneSectionStatus      ?? {},
                    lesionFieldStatus:      lesionFieldStatus      ?? {},
                    lesionSectionStatus:    lesionSectionStatus    ?? {},
                    assayFieldStatus:       assayFieldStatus       ?? {},
                    assaySectionStatus:     assaySectionStatus     ?? {},
                    phenotypeFieldStatus:   phenotypeFieldStatus   ?? {},
                    phenotypeSectionStatus: phenotypeSectionStatus ?? {},
                    // Submission-level comments key off the submission's
                    // ZDB-ID. Nested aggregates set their own recId in
                    // their respective list renderers' child configs.
                    recId: submission?.zdbID ?? null,
                }}
                onChange={({ data }) => {
                    if (readonly) {return;}
                    setFormData(data as FormData);
                }}
            />
        </div>
    );
}
