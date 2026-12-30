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
import { StatusBadge } from '../../components/StatusBadge';
import { FieldHistory } from '../../components/FieldHistory';
import { FieldComments } from '../../components/FieldComments';
import { FieldAccessories } from '../../components/FieldAccessories';
import { ValueDisplay } from '../../components/ValueDisplay';
import { UNKNOWN_ANSWER } from '../../api/types';

/**
 * Yes/No radio for nullable booleans. Matches the reference form's pattern:
 * no radio is checked until the user picks, and once picked stays answered
 * (no "Unspecified" option to un-set).
 *
 * A third "Unknown" radio appears when the field's schema lists UNKNOWN_ANSWER in
 * its enum (YesNoUnknownSchema, ZFIN-10617) — the schema is the single place
 * a field opts in, so there is no matching uiSchema option to keep in step.
 *
 * Tester: any Control whose uiSchema sets options.widget = 'yesNoRadio'.
 */
function YesNoRadioRenderer({ data, handleChange, path, label, visible, config, uischema, schema }: ControlProps) {
    if (visible === false) {return null;}
    const fieldName = leafOf(path);
    const labelId = fieldLabelId(config, fieldName);
    const name = `${fieldDomId(config, fieldName)}-group`;
    const view = viewConfigFrom(config);
    const allowUnknown = schema.enum?.includes(UNKNOWN_ANSWER) === true;

    if (view.readonly) {
        return (
            <tr>
                <th className='text-nowrap pr-3' scope='row' style={{ width: '1%' }} id={labelId}>
                    <StatusBadge status={view.fieldStatus[fieldName]}/>
                    {label}
                </th>
                <td>
                    <ValueDisplay value={data === UNKNOWN_ANSWER ? 'Unknown' : data}/>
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

    return (
        <tr>
            <th className='text-nowrap pr-3' scope='row' style={{ width: '1%' }} id={labelId}>
                <StatusBadge status={view.fieldStatus[fieldName]}/>
                {label}
                <FieldAccessories view={view} fieldName={fieldName} label={label ?? fieldName} uischema={uischema}/>
            </th>
            <td>
                <div role='radiogroup' aria-labelledby={labelId}>
                    <div className='form-check form-check-inline'>
                        <input
                            type='radio'
                            id={`${fieldDomId(config, fieldName)}-true`}
                            className='form-check-input'
                            name={name}
                            value='true'
                            checked={data === true}
                            onChange={() => handleChange(path, true)}
                        />
                        <label className='form-check-label' htmlFor={`${fieldDomId(config, fieldName)}-true`}>Yes</label>
                    </div>
                    <div className='form-check form-check-inline'>
                        <input
                            type='radio'
                            id={`${fieldDomId(config, fieldName)}-false`}
                            className='form-check-input'
                            name={name}
                            value='false'
                            checked={data === false}
                            onChange={() => handleChange(path, false)}
                        />
                        <label className='form-check-label' htmlFor={`${fieldDomId(config, fieldName)}-false`}>No</label>
                    </div>
                    {allowUnknown && (
                        <div className='form-check form-check-inline'>
                            <input
                                type='radio'
                                id={`${fieldDomId(config, fieldName)}-unknown`}
                                className='form-check-input'
                                name={name}
                                value={UNKNOWN_ANSWER}
                                checked={data === UNKNOWN_ANSWER}
                                onChange={() => handleChange(path, UNKNOWN_ANSWER)}
                            />
                            <label className='form-check-label' htmlFor={`${fieldDomId(config, fieldName)}-unknown`}>Unknown</label>
                        </div>
                    )}
                </div>
            </td>
        </tr>
    );
}

export const yesNoRadioRendererEntry: JsonFormsRendererRegistryEntry = {
    tester: rankWith(20, and(isControl, optionIs('widget', 'yesNoRadio'))),
    renderer: withJsonFormsControlProps(YesNoRadioRenderer),
};
