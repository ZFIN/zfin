import { describe, it, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import * as fs from 'node:fs';
import * as path from 'node:path';
import { cleanup, fireEvent, screen, waitFor } from '@testing-library/react';
import { renderForm } from './renderHelpers';
import {
    displayToHpf,
    hpfToDisplay,
    shownUnit,
    unitFor,
} from '../schemaForm/renderers/PhenotypeTimingRenderer';

/**
 * The timing row's units (ZFIN-10632 added mpf). The wire value is always
 * whole hpf; the unit picked is saved as timeUnit (ZFIN-10671) and decides
 * what the curator types and sees.
 */

const SNAPSHOT = path.resolve(
    __dirname, '../../../../../test/resources/zirc/snapshot/phenotype.form-schema.json',
);

function timingForm(
    hpfStart: number | null, hpfEnd: number | null, readonly = false, timeUnit: string | null = null,
) {
    const snap = JSON.parse(fs.readFileSync(SNAPSHOT, 'utf8'));
    return renderForm({
        schema: snap.schema,
        uischema: snap.uiSchema,
        data: { description: 'd', hpfStart, hpfEnd, timeUnit, attachments: [] },
        config: { phenotypeId: 1, readonly },
    });
}

function radio(unit: string): HTMLInputElement {
    return screen.getByLabelText(unit) as HTMLInputElement;
}

describe('phenotype timing units', () => {
    afterEach(() => cleanup());

    it('converts between hpf and each unit', () => {
        assert.equal(displayToHpf('3', 'mpf'), 2160);
        assert.equal(displayToHpf('1.5', 'mpf'), 1080);
        assert.equal(displayToHpf('5', 'dpf'), 120);
        assert.equal(displayToHpf('30', 'hpf'), 30);
        assert.equal(displayToHpf('', 'mpf'), null);
        assert.equal(hpfToDisplay(2160, 'mpf'), '3');
        assert.equal(hpfToDisplay(1080, 'mpf'), '1.50');
        assert.equal(hpfToDisplay(null, 'mpf'), '');
    });

    it('picks the largest unit both values are whole numbers of', () => {
        assert.equal(unitFor(2160, 4320), 'mpf');
        assert.equal(unitFor(2160, null), 'mpf');
        assert.equal(unitFor(720, 744), 'dpf', '744 hpf is 31 days, not whole months');
        assert.equal(unitFor(48, 72), 'dpf');
        assert.equal(unitFor(30, 48), 'hpf');
        assert.equal(unitFor(null, null), 'hpf');
        assert.equal(unitFor(0, null), 'hpf');
    });

    it('shows the saved unit, and works one out only when none was saved', () => {
        assert.equal(shownUnit('hpf', 48, null), 'hpf', '48 entered in hpf stays hpf');
        assert.equal(shownUnit('dpf', 720, 1440), 'dpf', '30-60 entered in dpf stays dpf');
        assert.equal(shownUnit(null, 48, null), 'dpf');
        assert.equal(shownUnit(undefined, 2160, null), 'mpf');
        assert.equal(shownUnit('weeks', 48, null), 'dpf', 'an unknown unit is ignored');
    });

    it('offers hpf, dpf and mpf', () => {
        timingForm(null, null);
        for (const u of ['hpf', 'dpf', 'mpf']) {
            assert.ok(radio(u), `${u} option should render`);
        }
        assert.equal(radio('hpf').checked, true, 'an empty row opens in hpf');
    });

    it('reopens a value entered in months in mpf', () => {
        timingForm(2160, 4320);
        assert.equal(radio('mpf').checked, true);
        assert.ok(screen.queryByDisplayValue('3'), '2160 hpf should show as 3');
        assert.ok(screen.queryByDisplayValue('6'), '4320 hpf should show as 6');
    });

    it('redisplays the stored value when the unit changes', () => {
        timingForm(2160, null);
        fireEvent.click(radio('dpf'));
        assert.ok(screen.queryByDisplayValue('90'), '2160 hpf should show as 90 dpf');
        fireEvent.click(radio('hpf'));
        assert.ok(screen.queryByDisplayValue('2160'));
    });

    it('reopens in the unit the value was entered in (ZFIN-10671)', () => {
        timingForm(48, null, false, 'hpf');
        assert.equal(radio('hpf').checked, true, '48 entered in hpf must not reopen as 2 dpf');
        assert.ok(screen.queryByDisplayValue('48'));
    });

    it('saves the unit picked', async () => {
        const form = timingForm(null, null);
        fireEvent.click(radio('dpf'));
        await waitFor(() => assert.equal(form.latest().timeUnit, 'dpf'));
        const [start] = screen.getAllByRole('spinbutton') as HTMLInputElement[];
        fireEvent.change(start, { target: { value: '6' } });
        fireEvent.blur(start);
        await waitFor(() => assert.equal(form.latest().hpfStart, 144, '6 dpf is stored as 144 hpf'));
        assert.equal(form.latest().timeUnit, 'dpf');
    });

    it('stores a value typed in mpf as hpf', () => {
        timingForm(null, null);
        fireEvent.click(radio('mpf'));
        const [start] = screen.getAllByRole('spinbutton') as HTMLInputElement[];
        fireEvent.change(start, { target: { value: '2' } });
        fireEvent.blur(start);
        // Switching to hpf shows what was written to hpfStart.
        fireEvent.click(radio('hpf'));
        assert.ok(screen.queryByDisplayValue('1440'), '2 mpf should be stored as 1440 hpf');
    });

    it('shows the read-only row in the stored values\' unit', () => {
        timingForm(2160, 4320, true);
        assert.ok(screen.queryByText('3 mpf – 6 mpf'));
    });

    it('shows the read-only row in the saved unit', () => {
        timingForm(720, 1440, true, 'dpf');
        assert.ok(screen.queryByText('30 dpf – 60 dpf'), 'not 1 mpf – 2 mpf');
    });
});
