import { describe, it, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { cleanup, screen, waitFor, fireEvent } from '@testing-library/react';
import {
    AMINO_ACIDS,
    TRANSCRIPT_CONSEQUENCES,
    renderForm,
    stringSchema,
} from './renderHelpers';

/**
 * Behavioural coverage for the widgets added in Phase 0 of the lesion-form
 * batch. These drive a real <JsonForms>, so a renderer is only reached if its
 * tester matches — the same dispatch the app uses.
 *
 * Complements widgetRegistry.test.ts, which checks that widgets declared by
 * the server are registered at all. This checks that they behave once they
 * are.
 */

afterEach(() => {
    cleanup();
});

const control = (widget: string, scope: string, options: Record<string, unknown> = {}) => ({
    type: 'VerticalLayout',
    elements: [{ type: 'Control', scope: `#/properties/${scope}`, options: { widget, ...options } }],
});

describe('nucleotideSequence widget', () => {
    it('normalizes typed input to bases and shows the count', async () => {
        const h = renderForm({
            schema: stringSchema('deletedSequence'),
            uischema: control('nucleotideSequence', 'deletedSequence'),
            data: { deletedSequence: '' },
        });
        const input = screen.getByLabelText('deletedSequence') as HTMLInputElement;

        fireEvent.change(input, { target: { value: 'acgt 123 nnxx acgt' } });

        await waitFor(() => {
            assert.equal(h.latest().deletedSequence, 'ACGTACGT');
        });
        assert.ok(screen.getByText('8 bp'), 'expected a live base count');
        h.cleanupFetch();
    });

    it('drops a FASTA header rather than mining it for bases', async () => {
        const h = renderForm({
            schema: stringSchema('deletedSequence'),
            uischema: control('nucleotideSequence', 'deletedSequence', { multi: true }),
            data: { deletedSequence: '' },
        });
        const input = screen.getByLabelText('deletedSequence') as HTMLTextAreaElement;

        fireEvent.change(input, { target: { value: '>seq1 description here\nACGT' } });

        await waitFor(() => {
            // "description" contributes C, T and N to a per-character filter.
            assert.equal(h.latest().deletedSequence, 'ACGT');
        });
        h.cleanupFetch();
    });

    it('honours a per-Control alphabet that widens the default', async () => {
        // Default is strict ACGT; a Control can opt back into N.
        const h = renderForm({
            schema: stringSchema('crisprSequence'),
            uischema: control('nucleotideSequence', 'crisprSequence', { alphabet: 'ACGTN' }),
            data: { crisprSequence: '' },
        });
        fireEvent.change(screen.getByLabelText('crisprSequence'), { target: { value: 'ACGTN' } });
        await waitFor(() => {
            assert.equal(h.latest().crisprSequence, 'ACGTN');
        });
        h.cleanupFetch();
    });

    it('drops N when the Control does not widen the alphabet', async () => {
        const h = renderForm({
            schema: stringSchema('deletedSequence'),
            uischema: control('nucleotideSequence', 'deletedSequence'),
            data: { deletedSequence: '' },
        });
        fireEvent.change(screen.getByLabelText('deletedSequence'), { target: { value: 'ACGTN' } });
        await waitFor(() => {
            assert.equal(h.latest().deletedSequence, 'ACGT');
        });
        h.cleanupFetch();
    });

    it('says why a typed character vanished, and names the alphabet', async () => {
        const h = renderForm({
            schema: stringSchema('deletedSequence'),
            uischema: control('nucleotideSequence', 'deletedSequence'),
            data: { deletedSequence: 'ACG' },
        });
        fireEvent.change(screen.getByLabelText('deletedSequence'), { target: { value: 'ACGX' } });

        await waitFor(() => {
            assert.ok(screen.getByRole('alert'), 'expected an out-of-alphabet warning');
        });
        assert.match(screen.getByRole('alert').textContent ?? '', /ACGT only allowed characters/);
        h.cleanupFetch();
    });

    it('names the widened alphabet when the Control declares one', async () => {
        const h = renderForm({
            schema: stringSchema('crisprSequence'),
            uischema: control('nucleotideSequence', 'crisprSequence', { alphabet: 'ACGTN' }),
            data: { crisprSequence: '' },
        });
        fireEvent.change(screen.getByLabelText('crisprSequence'), { target: { value: 'ACGTNX' } });

        await waitFor(() => {
            assert.match(screen.getByRole('alert').textContent ?? '',
                /ACGTN only allowed characters/);
        });
        h.cleanupFetch();
    });

    it('stays quiet when a paste only loses formatting', async () => {
        const h = renderForm({
            schema: stringSchema('deletedSequence'),
            uischema: control('nucleotideSequence', 'deletedSequence', { multi: true }),
            data: { deletedSequence: '' },
        });
        fireEvent.change(screen.getByLabelText('deletedSequence'),
            { target: { value: '>seq1 header\n   1  acgt acgt\n   9  ggtt aacc' } });

        await waitFor(() => {
            assert.equal(h.latest().deletedSequence, 'ACGTACGTGGTTAACC');
        });
        assert.equal(screen.queryAllByRole('alert').length, 0,
            'tidying up a pasted FASTA is not a user error');
        h.cleanupFetch();
    });

    // Real timers: the renderer's dismissal is a plain setTimeout, and
    // node:test's mock timers replace the global setTimeout that waitFor
    // itself polls on, so faking them here deadlocks the test.
    it('withdraws the warning on its own after a few seconds', async () => {
        const h = renderForm({
            schema: stringSchema('deletedSequence'),
            uischema: control('nucleotideSequence', 'deletedSequence'),
            data: { deletedSequence: '' },
        });
        fireEvent.change(screen.getByLabelText('deletedSequence'), { target: { value: 'X' } });
        await waitFor(() => {
            assert.ok(screen.getByRole('alert'));
        });

        // Count, not the node itself: a failing assert.equal(node, null)
        // makes node:assert deep-inspect a jsdom element — which reaches
        // ownerDocument and defaultView — and waitFor would do that on
        // every poll until the timer fired, which exhausts memory.
        await waitFor(() => {
            assert.equal(screen.queryAllByRole('alert').length, 0);
        }, { timeout: 8000, interval: 250 });
        h.cleanupFetch();
    });
});

describe('vocabularySelect widget', () => {
    it('offers the vocabulary with amino-acid abbreviations and stores the term id', async () => {
        const h = renderForm({
            schema: stringSchema('aaChangeFrom'),
            uischema: control('vocabularySelect', 'aaChangeFrom', { vocabulary: 'amino_acid_term' }),
            data: { aaChangeFrom: '' },
            vocabularies: { amino_acid_term: AMINO_ACIDS },
        });

        await waitFor(() => {
            assert.ok(screen.getByRole('option', { name: 'Ala [A]' }));
        });
        // "Stop" has no abbreviation, so it stays a bare label.
        assert.ok(screen.getByRole('option', { name: 'Stop' }));

        fireEvent.change(screen.getByLabelText('aaChangeFrom'), { target: { value: 'ZDB-TERM-2' } });
        await waitFor(() => {
            assert.equal(h.latest().aaChangeFrom, 'ZDB-TERM-2');
        });
        h.cleanupFetch();
    });

    it('keeps an option for a stored value the vocabulary no longer offers', async () => {
        const h = renderForm({
            schema: stringSchema('aaChangeFrom'),
            uischema: control('vocabularySelect', 'aaChangeFrom', { vocabulary: 'amino_acid_term' }),
            data: { aaChangeFrom: 'ZDB-TERM-RETIRED' },
            vocabularies: { amino_acid_term: AMINO_ACIDS },
        });

        await waitFor(() => {
            assert.ok(screen.getByRole('option', { name: /unrecognized/ }));
        });
        // The select must still reflect the stored value, not silently show
        // the placeholder while the field holds something.
        assert.equal((screen.getByLabelText('aaChangeFrom') as HTMLSelectElement).value,
            'ZDB-TERM-RETIRED');
        h.cleanupFetch();
    });

    it('disables itself and says so when the vocabulary fails to load', async () => {
        const h = renderForm({
            schema: stringSchema('aaChangeFrom'),
            uischema: control('vocabularySelect', 'aaChangeFrom', { vocabulary: 'amino_acid_term' }),
            data: { aaChangeFrom: '' },
            // No fixtures -> the stub returns 500.
        });

        await waitFor(() => {
            assert.ok(screen.getByText(/Could not load/));
        });
        assert.equal((screen.getByLabelText('aaChangeFrom') as HTMLSelectElement).disabled, true);
        h.cleanupFetch();
    });
});

describe('vocabularyMultiSelect widget', () => {
    const uischema = {
        type: 'VerticalLayout',
        elements: [{
            type: 'Control',
            scope: '#/properties/transcriptConsequences',
            options: { widget: 'vocabularyMultiSelect', vocabulary: 'transcript_consequence_term' },
        }],
    };
    const schema = {
        type: 'object',
        properties: {
            transcriptConsequences: {
                type: 'array',
                title: 'transcriptConsequences',
                items: { type: 'string' },
            },
        },
    };

    // ZFIN-10670: picking a term used to only stage it, behind a separate
    // "+ Add consequence" button. A curator who picked and moved on saw the
    // term in the select but nothing was stored, so it was gone after logout.
    it('adds a term as soon as it is picked, with no Add button to press', async () => {
        const h = renderForm({
            schema,
            uischema,
            data: { transcriptConsequences: [] },
            vocabularies: { transcript_consequence_term: TRANSCRIPT_CONSEQUENCES },
        });

        await waitFor(() => {
            assert.ok(screen.getByRole('option', { name: 'premature stop' }));
        });
        assert.equal(screen.queryByRole('button', { name: /add/i }), null,
            'there must be no second step that a pick can wait on');
        fireEvent.change(screen.getByLabelText('transcriptConsequences'),
            { target: { value: 'ZDB-TERM-10' } });

        await waitFor(() => {
            assert.deepEqual(h.latest().transcriptConsequences, ['ZDB-TERM-10']);
        });
        // Already chosen, so it drops out of the picker.
        assert.equal(screen.queryByRole('option', { name: 'premature stop' }), null);
        // And the select is back on its placeholder: a term only ever shows
        // as chosen in the list, which is what gets saved.
        assert.equal((screen.getByLabelText('transcriptConsequences') as HTMLSelectElement).value, '');
        h.cleanupFetch();
    });

    it('adds a second pick to the first', async () => {
        const h = renderForm({
            schema,
            uischema,
            data: { transcriptConsequences: ['ZDB-TERM-10'] },
            vocabularies: { transcript_consequence_term: TRANSCRIPT_CONSEQUENCES },
        });

        await waitFor(() => {
            assert.ok(screen.getByRole('option', { name: 'frameshift' }));
        });
        fireEvent.change(screen.getByLabelText('transcriptConsequences'),
            { target: { value: 'ZDB-TERM-12' } });

        await waitFor(() => {
            assert.deepEqual(h.latest().transcriptConsequences, ['ZDB-TERM-10', 'ZDB-TERM-12']);
        });
        h.cleanupFetch();
    });

    it('shows the addLabel option as the placeholder', async () => {
        const h = renderForm({
            schema,
            uischema: {
                ...uischema,
                elements: [{ ...uischema.elements[0],
                    options: { ...uischema.elements[0].options, addLabel: '+ Add consequence' } }],
            },
            data: { transcriptConsequences: [] },
            vocabularies: { transcript_consequence_term: TRANSCRIPT_CONSEQUENCES },
        });

        await waitFor(() => {
            assert.ok(screen.getByRole('option', { name: '+ Add consequence' }));
        });
        h.cleanupFetch();
    });

    it('removes a chosen term', async () => {
        const h = renderForm({
            schema,
            uischema,
            data: { transcriptConsequences: ['ZDB-TERM-10', 'ZDB-TERM-11'] },
            vocabularies: { transcript_consequence_term: TRANSCRIPT_CONSEQUENCES },
        });

        await waitFor(() => {
            assert.ok(screen.getByRole('button', { name: 'Remove premature stop' }));
        });
        fireEvent.click(screen.getByRole('button', { name: 'Remove premature stop' }));

        await waitFor(() => {
            assert.deepEqual(h.latest().transcriptConsequences, ['ZDB-TERM-11']);
        });
        h.cleanupFetch();
    });
});

describe('aminoAcidChange widget', () => {
    const schema = {
        type: 'object',
        properties: {
            aaChangeFrom: { type: 'string', title: 'Amino Acid Change' },
            aaChangeTo: { type: 'string' },
            aaPosition: { type: 'integer' },
        },
    };
    const uischema = control('aminoAcidChange', 'aaChangeFrom', {
        vocabulary: 'amino_acid_term',
        toField: 'aaChangeTo',
        positionField: 'aaPosition',
    });

    it('writes the named sibling fields, not just the bound one', async () => {
        const h = renderForm({
            schema,
            uischema,
            data: { aaChangeFrom: '', aaChangeTo: '', aaPosition: null },
            vocabularies: { amino_acid_term: AMINO_ACIDS },
        });

        // Wait for an option, not merely for the select: both residue selects
        // are disabled until the vocabulary resolves, and fireEvent.change on
        // a disabled control is a silent no-op.
        await waitFor(() => {
            assert.ok(screen.getAllByRole('option', { name: 'Ala [A]' }).length > 0);
        });

        fireEvent.change(screen.getByLabelText('Amino Acid Change from'),
            { target: { value: 'ZDB-TERM-2' } });
        await waitFor(() => {
            assert.equal(h.latest().aaChangeFrom, 'ZDB-TERM-2');
        });

        fireEvent.change(screen.getByLabelText('Amino Acid Change to'),
            { target: { value: 'ZDB-TERM-3' } });
        await waitFor(() => {
            assert.equal(h.latest().aaChangeTo, 'ZDB-TERM-3');
        });

        fireEvent.change(screen.getByLabelText('Amino Acid Change position'), { target: { value: '12' } });
        await waitFor(() => {
            assert.equal(h.latest().aaPosition, 12);
        });

        // The point of the widget: one Control, three fields written, and the
        // earlier writes survive the later ones.
        assert.equal(h.latest().aaChangeFrom, 'ZDB-TERM-2');
        assert.equal(h.latest().aaChangeTo, 'ZDB-TERM-3');
        h.cleanupFetch();
    });

    it('writes a position range when an end field is configured', async () => {
        const rangeSchema = {
            type: 'object',
            properties: {
                aaChangeFrom: { type: 'string', title: 'Amino Acid Change' },
                aaChangeTo: { type: 'string' },
                aaPositionStart: { type: 'integer' },
                aaPositionEnd: { type: 'integer' },
            },
        };
        const rangeUi = control('aminoAcidChange', 'aaChangeFrom', {
            vocabulary: 'amino_acid_term',
            toField: 'aaChangeTo',
            positionField: 'aaPositionStart',
            positionEndField: 'aaPositionEnd',
        });
        const h = renderForm({
            schema: rangeSchema,
            uischema: rangeUi,
            data: { aaChangeFrom: '', aaChangeTo: '', aaPositionStart: null, aaPositionEnd: null },
            vocabularies: { amino_acid_term: AMINO_ACIDS },
        });

        await waitFor(() => {
            assert.ok(screen.getByLabelText('Amino Acid Change position end'));
        });
        fireEvent.change(screen.getByLabelText('Amino Acid Change position'),
            { target: { value: '12' } });
        await waitFor(() => {
            assert.equal(h.latest().aaPositionStart, 12);
        });
        fireEvent.change(screen.getByLabelText('Amino Acid Change position end'),
            { target: { value: '15' } });
        await waitFor(() => {
            assert.equal(h.latest().aaPositionEnd, 15);
        });
        assert.equal(h.latest().aaPositionStart, 12);
        h.cleanupFetch();
    });

    it('renders a single position box when no end field is configured', async () => {
        // The end is opt-in, so a form that wants one coordinate gets one box
        // rather than a range with a permanently empty half.
        const h = renderForm({
            schema,
            uischema,
            data: { aaChangeFrom: '', aaChangeTo: '', aaPosition: null },
            vocabularies: { amino_acid_term: AMINO_ACIDS },
        });
        await waitFor(() => {
            assert.ok(screen.getByLabelText('Amino Acid Change position'));
        });
        assert.equal(screen.queryByLabelText('Amino Acid Change position end'), null);
        h.cleanupFetch();
    });

    it('clears the position to null rather than NaN when emptied', async () => {
        const h = renderForm({
            schema,
            uischema,
            data: { aaChangeFrom: '', aaChangeTo: '', aaPosition: 7 },
            vocabularies: { amino_acid_term: AMINO_ACIDS },
        });

        await waitFor(() => {
            assert.ok(screen.getByLabelText('Amino Acid Change position'));
        });
        fireEvent.change(screen.getByLabelText('Amino Acid Change position'), { target: { value: '' } });

        await waitFor(() => {
            assert.equal(h.latest().aaPosition, null);
        });
        h.cleanupFetch();
    });
});

describe('attachmentsList widget', () => {
    // The two buckets differ only by uischema options, so these assert that
    // each option actually reaches the DOM / the request — a dropped option
    // would look identical to the untouched bucket on screen.
    const schema = {
        type: 'object',
        properties: {
            protocolDocuments: {
                type: 'array',
                title: 'Protocol Documentation',
                maxItems: 10,
                items: { type: 'object', properties: { id: { type: 'number' } } },
            },
        },
    };
    // Mirrors what ZircAttachmentKind.PROTOCOL_DOC emits: one dot-less
    // extension list, from which the widget derives both the picker filter
    // and the helper text. There is no separate accept/helpText option --
    // that is the point, so the two cannot disagree.
    const uischema = control('attachmentsList', 'protocolDocuments', {
        label: 'Protocol Documentation',
        attachmentKind: 'protocol_doc',
        acceptedExtensions: ['pdf', 'docx', 'doc', 'txt', 'rtf', 'odt'],
    });

    it('shows the bucket heading, the accepted types and a matching picker filter', () => {
        const h = renderForm({
            schema,
            uischema,
            data: { protocolDocuments: [] },
            config: { assayId: 7 },
        });

        assert.ok(screen.getByText('Protocol Documentation'), 'expected the bucket heading');
        assert.ok(
            screen.getByText('Accepted file types: .pdf, .docx, .doc, .txt, .rtf, .odt'),
            'expected the helper text listing accepted types',
        );
        const input = h.container.querySelector('input[type=file]') as HTMLInputElement;
        assert.equal(input.getAttribute('accept'), '.pdf,.docx,.doc,.txt,.rtf,.odt');
        h.cleanupFetch();
    });

    it('posts the bucket kind alongside the file so the server files it correctly', async () => {
        const h = renderForm({
            schema,
            uischema,
            data: { protocolDocuments: [] },
            config: { assayId: 7 },
        });
        // renderForm's stub only understands the vocabulary endpoint; swap in
        // one that records the upload. Restored by cleanupFetch below.
        let seen: { url: string; body: FormData } | null = null;
        globalThis.fetch = (async (url: RequestInfo | URL, init?: RequestInit) => {
            seen = { url: String(url), body: init?.body as FormData };
            return new Response(JSON.stringify({ id: 7, protocolDocuments: [] }), {
                status: 200,
                headers: { 'Content-Type': 'application/json' },
            });
        }) as typeof globalThis.fetch;

        const input = h.container.querySelector('input[type=file]') as HTMLInputElement;
        const file = new File(['protocol'], 'protocol.docx', { type: 'application/octet-stream' });
        fireEvent.change(input, { target: { files: [file] } });

        await waitFor(() => {
            assert.ok(seen, 'expected an upload request');
        });
        assert.match(seen!.url, /\/assays\/7\/attachments$/);
        assert.equal(seen!.body.get('kind'), 'protocol_doc');
        assert.equal((seen!.body.get('file') as File).name, 'protocol.docx');
        h.cleanupFetch();
    });

    it('surfaces the server\'s reason for a rejected file, not just the status', async () => {
        // The point of validating the bucket is telling the curator which
        // types are accepted; RFC 7807 puts that in `detail` and the generic
        // status label in `title`, so a client that shows `title` reduces
        // every rejection to an unactionable "Bad Request".
        //
        // The file here has to be one the widget's own extension guard lets
        // through, or the request is never made and there is no server
        // message to surface. That is not a contrivance: the client's list
        // comes from a schema fetched when the page loaded, so a page left
        // open across a change to ZircAttachmentKind will happily send a file
        // the server now refuses. The server check is the authoritative one
        // and this is the path that proves its message reaches the curator.
        const h = renderForm({
            schema,
            uischema,
            data: { protocolDocuments: [] },
            config: { assayId: 7 },
        });
        globalThis.fetch = (async () => new Response(JSON.stringify({
            type: 'https://zfin.org/problems/bad-request',
            title: 'Bad Request',
            status: 400,
            detail: 'protocol.rtf is not an accepted file type for Protocol '
                + 'Documentation. Accepted file types: .pdf, .docx, .doc, .txt',
        }), {
            status: 400,
            headers: { 'Content-Type': 'application/problem+json' },
        })) as typeof globalThis.fetch;

        const input = h.container.querySelector('input[type=file]') as HTMLInputElement;
        fireEvent.change(input, {
            target: { files: [new File(['x'], 'protocol.rtf', { type: 'application/rtf' })] },
        });

        await waitFor(() => {
            assert.ok(
                screen.getByText(/Accepted file types: \.pdf, \.docx/),
                'expected the accepted-types list in the error',
            );
        });
        assert.equal(screen.queryByText('Bad Request'), null);
        h.cleanupFetch();
    });

    it('omits kind when the bucket declares none, letting the server default', async () => {
        const h = renderForm({
            schema: {
                type: 'object',
                properties: { attachments: { type: 'array', items: { type: 'object' } } },
            },
            uischema: control('attachmentsList', 'attachments', { label: 'Annotated gel images' }),
            data: { attachments: [] },
            config: { assayId: 7 },
        });
        let seen: FormData | null = null;
        globalThis.fetch = (async (_url: RequestInfo | URL, init?: RequestInit) => {
            seen = init?.body as FormData;
            return new Response(JSON.stringify({ id: 7, attachments: [] }), {
                status: 200,
                headers: { 'Content-Type': 'application/json' },
            });
        }) as typeof globalThis.fetch;

        const input = h.container.querySelector('input[type=file]') as HTMLInputElement;
        fireEvent.change(input, {
            target: { files: [new File(['x'], 'gel.png', { type: 'image/png' })] },
        });

        await waitFor(() => {
            assert.ok(seen, 'expected an upload request');
        });
        assert.equal(seen!.get('kind'), null);
        h.cleanupFetch();
    });
});

describe('yesNoRadio widget', () => {
    const yesNoSchema = (withUnknown: boolean) => ({
        type: 'object',
        properties: {
            lethal: withUnknown
                ? { title: 'lethal', type: ['boolean', 'string', 'null'], enum: [true, false, 'unknown', null] }
                : { title: 'lethal', type: ['boolean', 'null'] },
        },
    });

    // ZFIN-10672: with lethality asked in every phenotype, two cards with the
    // same yes/no field are open at once. The ids and the radio-group name were
    // built from the field name alone, so the second card's "No" label pointed
    // at the first card's radio and its answer was saved to the first phenotype.
    it('keeps two cards with the same field apart', async () => {
        const first = renderForm({
            schema: yesNoSchema(true),
            uischema: control('yesNoRadio', 'lethal'),
            data: { lethal: true },
            config: { recId: 'ZIRC-PHEN-1' },
        });
        const second = renderForm({
            schema: yesNoSchema(true),
            uischema: control('yesNoRadio', 'lethal'),
            data: { lethal: null },
            config: { recId: 'ZIRC-PHEN-3' },
        });

        const noLabels = screen.getAllByText('No');
        assert.equal(noLabels.length, 2);
        fireEvent.click(noLabels[1]);

        await waitFor(() => {
            assert.equal(second.latest().lethal, false);
        });
        assert.equal(first.latest().lethal, true, 'the first card must not change');
        const yes = screen.getAllByLabelText('Yes') as HTMLInputElement[];
        assert.equal(yes[0].checked, true, 'the first card Yes stays checked');
        assert.notEqual(yes[0].name, yes[1].name, 'each card is its own radio group');
        assert.notEqual(yes[0].id, yes[1].id);
        first.cleanupFetch();
        second.cleanupFetch();
    });

    it('offers only Yes and No for a plain nullable boolean', () => {
        const h = renderForm({
            schema: yesNoSchema(false),
            uischema: control('yesNoRadio', 'lethal'),
            data: { lethal: null },
        });
        assert.equal(screen.queryByLabelText('Unknown'), null);
        assert.ok(screen.getByLabelText('Yes'));
        assert.ok(screen.getByLabelText('No'));
        h.cleanupFetch();
    });

    it('offers Unknown when the schema enum includes it, and writes the string', async () => {
        const h = renderForm({
            schema: yesNoSchema(true),
            uischema: control('yesNoRadio', 'lethal'),
            data: { lethal: true },
        });
        const unknown = screen.getByLabelText('Unknown') as HTMLInputElement;
        assert.equal(unknown.checked, false);

        fireEvent.click(unknown);

        await waitFor(() => {
            assert.equal(h.latest().lethal, 'unknown');
        });
        assert.equal((screen.getByLabelText('Yes') as HTMLInputElement).checked, false);
        h.cleanupFetch();
    });
});
