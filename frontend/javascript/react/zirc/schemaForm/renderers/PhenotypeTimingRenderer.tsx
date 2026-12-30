import * as React from 'react';
import {
    and,
    ControlProps,
    isControl,
    JsonFormsRendererRegistryEntry,
    optionIs,
    rankWith,
} from '@jsonforms/core';
import { useJsonForms, withJsonFormsControlProps } from '@jsonforms/react';
import { viewConfigFrom } from '../useViewConfig';

/**
 * Phenotype timing widget for the per-phenotype edit form (M8.1). The
 * Control is bound to {@code hpfStart} via {@code options.widget =
 * 'phenotypeTiming'}; the renderer reads {@code hpfEnd} and
 * {@code stage} from the parent form data via {@code useJsonForms}
 * and writes back to them through {@code handleChange}.
 *
 * <p>The row label comes from the bound field's schema title, not a literal
 * here: it used to read "Timing", and ZFIN-10449 replaced that with the
 * question spelled out. Since this widget draws the whole row from one
 * Control, the schema title is the only place that label can live, and
 * hardcoding it here made the schema change invisible.
 *
 * <p>The values are always integer hpf on the wire — selecting 'dpf'
 * multiplies by 24 on input and divides by 24 on display; 'mpf'
 * (ZFIN-10632) does the same with a 30-day month, 720 hpf. The unit picked
 * on the toggle is saved as {@code timeUnit} (ZFIN-10671), so the form and
 * the read-only view show the window in the unit it was entered in: 48 hpf
 * stays 48 hpf. A phenotype saved before the unit was stored has none; it
 * opens in the largest unit both values are whole numbers of (see
 * {@link unitFor}). {@code stage} is server-derived in the
 * legacy code path; here it's a read-only echo (TODO: re-derive
 * once the STAGE lookup is wired in).
 */
function PhenotypeTimingRenderer({ data, handleChange, path, config, label }: ControlProps) {
    const ctx = useJsonForms();
    const root = (ctx.core?.data ?? {}) as {
        hpfStart?: number | null;
        hpfEnd?: number | null;
        timeUnit?: string | null;
        stage?: string | null;
    };
    const hpfStart = (data ?? null) as number | null;
    const hpfEnd = root.hpfEnd ?? null;
    const savedUnit = root.timeUnit ?? null;
    const stage = root.stage ?? null;
    const view = viewConfigFrom(config);
    // JsonForms derives `label` from the schema title. Fall back to the old
    // literal so a Control without a title still labels its row.
    const rowLabel = label || 'Timing';

    if (view.readonly) {
        const shown = shownUnit(savedUnit, hpfStart, hpfEnd);
        const startDisplay = hpfStart == null ? '—' : `${hpfToDisplay(hpfStart, shown)} ${shown}`;
        const endDisplay = hpfEnd == null ? '' : ` – ${hpfToDisplay(hpfEnd, shown)} ${shown}`;
        return (
            <div className='form-group row mb-2'>
                <span className='col-sm-3 col-form-label'>{rowLabel}</span>
                <div className='col-sm-9'>
                    <span>{startDisplay}{endDisplay}</span>
                    {stage && (
                        <small className='form-text text-muted'>
                            Stage at 28.5°C: <em>{stage}</em>
                        </small>
                    )}
                </div>
            </div>
        );
    }

    const endPath = path.replace(/hpfStart$/, 'hpfEnd');
    const unitPath = path.replace(/hpfStart$/, 'timeUnit');
    // Picked once, from what the form opened with; after that the curator's
    // choice stands, so committing 48 in hpf doesn't flip to dpf.
    const [unit, setUnit] = React.useState<Unit>(() => shownUnit(savedUnit, hpfStart, hpfEnd));
    const chooseUnit = (u: Unit) => {
        setUnit(u);
        if (u !== savedUnit) {handleChange(unitPath, u);}
    };
    const [startDraft, setStartDraft] = React.useState<string>(hpfToDisplay(hpfStart, unit));
    const [endDraft, setEndDraft] = React.useState<string>(hpfToDisplay(hpfEnd, unit));

    React.useEffect(() => {
        setStartDraft(hpfToDisplay(hpfStart, unit));
        setEndDraft(hpfToDisplay(hpfEnd, unit));
    }, [hpfStart, hpfEnd, unit]);

    const commitStart = () => {
        const next = displayToHpf(startDraft, unit);
        if (next !== hpfStart) {handleChange(path, next);}
    };
    const commitEnd = () => {
        const next = displayToHpf(endDraft, unit);
        if (next !== hpfEnd) {handleChange(endPath, next);}
    };

    const unitGroupName = `phn-unit-${path}`;
    return (
        <div className='form-group row'>
            <span className='col-sm-3 col-form-label'>{rowLabel}</span>
            <div className='col-sm-9'>
                <div className='d-flex align-items-center flex-wrap' style={{ gap: 12 }}>
                    <div role='radiogroup' aria-label='Unit'>
                        {UNITS.map((u) => {
                            const id = `${unitGroupName}-${u}`;
                            return (
                                <div className='form-check form-check-inline' key={u}>
                                    <input
                                        type='radio'
                                        id={id}
                                        className='form-check-input'
                                        name={unitGroupName}
                                        value={u}
                                        checked={unit === u}
                                        onChange={() => chooseUnit(u)}
                                    />
                                    <label className='form-check-label' htmlFor={id}>{u}</label>
                                </div>
                            );
                        })}
                    </div>
                    <label className='mb-0 small text-muted'>Start</label>
                    <input
                        type='number'
                        step='any'
                        className='form-control'
                        style={{ maxWidth: 120 }}
                        value={startDraft}
                        onChange={(e) => setStartDraft(e.target.value)}
                        onBlur={commitStart}
                    />
                    <label className='mb-0 small text-muted'>End</label>
                    <input
                        type='number'
                        step='any'
                        className='form-control'
                        style={{ maxWidth: 120 }}
                        placeholder='(optional)'
                        value={endDraft}
                        onChange={(e) => setEndDraft(e.target.value)}
                        onBlur={commitEnd}
                    />
                </div>
                {stage && (
                    <small className='form-text text-muted'>
                        Stage at 28.5°C: <em>{stage}</em>
                    </small>
                )}
            </div>
        </div>
    );
}

type Unit = 'hpf' | 'dpf' | 'mpf';

const UNITS: readonly Unit[] = ['hpf', 'dpf', 'mpf'];

/** Hours per unit. A month is taken as 30 days (ZFIN-10632). */
const HOURS: Record<Unit, number> = { hpf: 1, dpf: 24, mpf: 30 * 24 };

/**
 * The unit to show the window in: the one it was entered in when that was
 * saved (ZFIN-10671), otherwise the one {@link unitFor} works out.
 */
export function shownUnit(
    saved: string | null | undefined, ...hpfValues: Array<number | null | undefined>
): Unit {
    return isUnit(saved) ? saved : unitFor(...hpfValues);
}

function isUnit(value: string | null | undefined): value is Unit {
    return (UNITS as readonly string[]).includes(value ?? '');
}

/**
 * The largest unit in which every non-null value is a whole number, or hpf
 * when there are no values. Start and end share one unit, so both must fit.
 */
export function unitFor(...hpfValues: Array<number | null | undefined>): Unit {
    const values = hpfValues.filter((v): v is number => v != null && v !== 0);
    if (values.length === 0) {return 'hpf';}
    for (const u of ['mpf', 'dpf'] as const) {
        if (values.every((v) => Number.isInteger(v / HOURS[u]))) {return u;}
    }
    return 'hpf';
}

export function hpfToDisplay(hpf: number | null, unit: Unit): string {
    if (hpf == null) {return '';}
    const n = hpf / HOURS[unit];
    return Number.isInteger(n) ? String(n) : n.toFixed(2);
}

export function displayToHpf(display: string, unit: Unit): number | null {
    if (!display.trim()) {return null;}
    const n = Number(display);
    if (!Number.isFinite(n)) {return null;}
    return Math.round(n * HOURS[unit]);
}

export const phenotypeTimingRendererEntry: JsonFormsRendererRegistryEntry = {
    tester: rankWith(20, and(isControl, optionIs('widget', 'phenotypeTiming'))),
    renderer: withJsonFormsControlProps(PhenotypeTimingRenderer),
};
