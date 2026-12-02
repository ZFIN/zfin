import { describe, it, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import * as fs from 'node:fs';
import * as path from 'node:path';
import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { renderForm } from './renderHelpers';

/**
 * ZFIN-10636: the submission's Background Changeable question accepts
 * "Unknown" as well as Yes and No. Rendered from the committed submission
 * snapshot, so this checks the real schema reaches the yesNoRadio widget.
 */

const SNAPSHOT = path.resolve(
    __dirname, '../../../../../test/resources/zirc/snapshot/submission.form-schema.json',
);

/** The Background section of the submission form, on its own. */
function backgroundForm(background: Record<string, unknown>) {
    const snap = JSON.parse(fs.readFileSync(SNAPSHOT, 'utf8'));
    const group = (snap.uiSchema.elements as Array<{ type: string; label?: string }>)
        .find((e) => e.type === 'Group' && e.label === 'Background');
    assert.ok(group, 'the submission uiSchema has a Background group');
    return renderForm({ schema: snap.schema, uischema: group, data: { background } });
}

function radio(label: string): HTMLInputElement {
    const all = screen.getAllByLabelText(label) as HTMLInputElement[];
    // Background Changeable is the section's last yes/no question.
    return all[all.length - 1];
}

describe('Background Changeable', () => {
    afterEach(() => cleanup());

    it('offers Unknown on Background Changeable only', () => {
        const h = backgroundForm({ backgroundChangeable: null });
        // Single-allelic submission is a plain yes/no question in the same section.
        assert.equal(screen.getAllByLabelText('Unknown').length, 1);
        assert.equal(screen.getAllByLabelText('Yes').length, 2);
        h.cleanupFetch();
    });

    it('shows a stored Unknown answer as selected', () => {
        const h = backgroundForm({ backgroundChangeable: 'unknown' });
        assert.equal(radio('Unknown').checked, true);
        assert.equal(radio('Yes').checked, false);
        assert.equal(radio('No').checked, false);
        h.cleanupFetch();
    });

    it('writes "unknown", and a later No replaces it', async () => {
        const h = backgroundForm({ backgroundChangeable: true });
        fireEvent.click(radio('Unknown'));
        await waitFor(() => {
            assert.equal((h.latest().background as Record<string, unknown>).backgroundChangeable, 'unknown');
        });
        fireEvent.click(radio('No'));
        await waitFor(() => {
            assert.equal((h.latest().background as Record<string, unknown>).backgroundChangeable, false);
        });
        h.cleanupFetch();
    });
});
