import * as React from 'react';
import {
    and,
    ControlProps,
    isControl,
    JsonFormsRendererRegistryEntry,
    optionIs,
    rankWith,
} from '@jsonforms/core';
import { withJsonFormsControlProps } from '@jsonforms/react';
import { viewConfigFrom, leafOf, commentsEnabled, fieldDomId, fieldLabelId } from '../useViewConfig';
import {
    DEFAULT_ALPHABET,
    baseCount,
    caretAfterNormalize,
    invalidCharacterMessage,
    invalidCharacters,
    normalizeSequence,
} from '../nucleotides';
import { StatusBadge } from '../../components/StatusBadge';
import { FieldHistory } from '../../components/FieldHistory';
import { FieldComments } from '../../components/FieldComments';
import { FieldAccessories } from '../../components/FieldAccessories';
import { ValueDisplay } from '../../components/ValueDisplay';

/**
 * How long the out-of-alphabet warning stays up, in ms.
 *
 * It dismisses on a timer rather than on the next accepted keystroke: the
 * character after a typo is usually the corrected one, and clearing on it
 * would pull the message away before it had been read.
 */
const WARNING_MS = 4000;

type NucleotideOptions = {
    alphabet?: string;
    /**
     * Shortest acceptable base count. Advisory only: a shorter value still
     * saves (the form autosaves as you type), but an inline message says so.
     */
    minBases?: number;
    /** Names the count, e.g. "Lesion size: 13 bp". Bare "13 bp" when unset. */
    sizeLabel?: string;
    multi?: boolean;
    placeholder?: string;
    helpText?: string;
    infoHref?: string;
};

/**
 * Constrained DNA-sequence input. Everything typed or pasted is uppercased
 * and reduced to `options.alphabet` (default ACGT), and the field carries a
 * live base count so a paste that silently lost content reads short. Typing
 * a character outside the alphabet raises a warning under the field for a
 * few seconds, so a keystroke that produces nothing says why.
 *
 * Ranks above both TextareaRowRenderer (20) and RowControlRenderer (10), so
 * a Control can keep `options.multi` for its textarea shape and still land
 * here.
 *
 * The count shown here is advisory. The stored lesion sizes are recomputed
 * server-side on every save (ZircSubmissionService#recalcLesionSizes) and
 * displayed by AutoSizeRenderer; this is just immediate feedback while
 * typing, which is why nothing is written back to a size field from here.
 */
function NucleotideSequenceRenderer({
    data,
    handleChange,
    path,
    label,
    required,
    errors,
    visible,
    uischema,
    config,
}: ControlProps) {
    const inputRef = React.useRef<HTMLInputElement & HTMLTextAreaElement>(null);
    // Set during onChange, applied after the controlled re-render paints.
    const caretRef = React.useRef<number | null>(null);
    const [warning, setWarning] = React.useState<string | null>(null);
    const warningTimer = React.useRef<ReturnType<typeof setTimeout> | null>(null);

    // Don't leave a dismissal pending against an unmounted field — the
    // lesion form mounts and unmounts these as conditional sections reveal.
    React.useEffect(() => () => {
        if (warningTimer.current != null) {clearTimeout(warningTimer.current);}
    }, []);

    React.useLayoutEffect(() => {
        const caret = caretRef.current;
        caretRef.current = null;
        if (caret != null && inputRef.current) {
            inputRef.current.setSelectionRange(caret, caret);
        }
    });

    if (visible === false) {return null;}

    const fieldName = leafOf(path);
    const inputId = fieldDomId(config, fieldName);
    const labelId = fieldLabelId(config, fieldName);
    const opts = ((uischema as { options?: NucleotideOptions } | undefined)?.options) ?? {};
    const alphabet = opts.alphabet ?? DEFAULT_ALPHABET;
    const sizeText = (v: string) =>
        `${opts.sizeLabel ? `${opts.sizeLabel}: ` : ''}${baseCount(v, alphabet)} bp`;
    const view = viewConfigFrom(config);
    const value = (data as string | undefined) ?? '';
    // Non-empty but short. An empty field is not "too short" — it is simply
    // not filled in yet, and the status badge on the detail page covers that.
    const bases = baseCount(value, alphabet);
    const tooShort = opts.minBases != null && bases > 0 && bases < opts.minBases;

    if (view.readonly) {
        return (
            <tr>
                <th className='text-nowrap pr-3' scope='row' style={{ width: '1%' }} id={labelId}>
                    <StatusBadge status={view.fieldStatus[fieldName]}/>
                    {label}
                </th>
                <td>
                    <div style={{ whiteSpace: 'pre-wrap', wordBreak: 'break-all' }}>
                        <ValueDisplay value={data}/>
                    </div>
                    {value !== '' && (
                        <small className='form-text text-muted'>{sizeText(value)}</small>
                    )}
                    <FieldHistory
                        recId={view.recId}
                        scope='field'
                        fieldName={fieldName}
                        label={label ?? fieldName}
                    />
                    {commentsEnabled(uischema) && (
                        <FieldComments
                            recId={view.recId}
                            scope='field'
                            fieldName={fieldName}
                            label={label ?? fieldName}
                        />
                    )}
                </td>
            </tr>
        );
    }

    const onChange = (
        e: React.ChangeEvent<HTMLInputElement | HTMLTextAreaElement>,
    ) => {
        const raw = e.target.value;
        const caret = e.target.selectionStart ?? raw.length;
        caretRef.current = caretAfterNormalize(raw, caret, alphabet);
        // The keystroke that silently does nothing is the one that needs
        // explaining; whitespace and margin numbering are dropped by design
        // and invalidCharacters() already excludes them.
        if (invalidCharacters(raw, alphabet).length > 0) {
            setWarning(invalidCharacterMessage(alphabet));
            if (warningTimer.current != null) {clearTimeout(warningTimer.current);}
            warningTimer.current = setTimeout(() => {
                warningTimer.current = null;
                setWarning(null);
            }, WARNING_MS);
        }
        handleChange(path, normalizeSequence(raw, alphabet));
    };

    const shared = {
        id: inputId,
        className: 'form-control',
        value,
        onChange,
        placeholder: opts.placeholder,
        spellCheck: false,
        autoComplete: 'off' as const,
        // Sequence is read in blocks; a proportional font makes miscounting
        // easy and makes the runs of identical bases hard to scan.
        style: { fontFamily: 'monospace' },
    };

    return (
        <tr>
            <th className='text-nowrap pr-3' scope='row' style={{ width: '1%' }} id={labelId}>
                <StatusBadge status={view.fieldStatus[fieldName]}/>
                <label htmlFor={inputId} className='mb-0'>
                    {label}{required ? ' *' : ''}
                </label>
                {opts.infoHref && (
                    <a
                        href={opts.infoHref}
                        target='_blank'
                        rel='noopener noreferrer'
                        className='ml-1 small'
                        aria-label={`More info about ${label}`}
                        title='More info'
                    >
                        (info)
                    </a>
                )}
                <FieldAccessories view={view} fieldName={fieldName} label={label ?? fieldName} uischema={uischema}/>
            </th>
            <td>
                <div style={{ maxWidth: '40em' }}>
                    {opts.multi
                        ? <textarea {...shared} ref={inputRef} rows={3}/>
                        : <input {...shared} ref={inputRef} type='text'/>}
                    <small className='form-text text-muted'>
                        {value === ''
                            ? `${alphabet.toUpperCase().split('').join(' / ')} only`
                            : sizeText(value)}
                        {opts.helpText && <> — {opts.helpText}</>}
                    </small>
                    {tooShort && (
                        <small className='form-text text-danger'>
                            At least {opts.minBases} bases expected — {bases} entered.
                        </small>
                    )}
                    {/*
                      * Below the length message, not above it: this one comes
                      * and goes on a timer, and putting it last means its
                      * appearance never shifts a line the reader is mid-way
                      * through.
                      */}
                    {warning && (
                        <small className='form-text text-danger' role='alert'>
                            {warning}
                        </small>
                    )}
                    {errors && <small className='text-danger'>{errors}</small>}
                </div>
            </td>
        </tr>
    );
}

export const nucleotideSequenceRendererEntry: JsonFormsRendererRegistryEntry = {
    tester: rankWith(30, and(isControl, optionIs('widget', 'nucleotideSequence'))),
    renderer: withJsonFormsControlProps(NucleotideSequenceRenderer),
};
