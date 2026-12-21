import React, { useMemo } from 'react';
import PropTypes from 'prop-types';
import useFetch from '../hooks/useFetch';
import { useForm } from '../hooks/useFormLite';
import http from '../utils/http';
import FormGroup from '../components/form/FormGroup';
import LoadingButton from '../components/LoadingButton';
import equal from 'fast-deep-equal';
import PublicationInput from '../components/form/PublicationInput';
import DEFAULT_PUB_SUGGESTIONS from '../constants/AntibodyPublications';


const AntibodyEditDetails = ({
    antibodyId,
    hostSpeciesList,
    immunogenSpeciesList,
    heavyChainIsotypes,
    lightChainIsotypes,
    clonalTypes
}) => {
    const {
        value: antibodyDetails,
        setValue: setAntibodyDetails,
    } = useFetch(`/action/api/antibody/${antibodyId}/details`, {
        defaultValue: {
            name: '',
            abregistryIDs: '',
            hostSpecies: '',
            immunogenSpecies: '',
            heavyChainIsotype: '',
            lightChainIsotype: '',
            clonalType: '',
        }
    });
    const hostSpeciesOptions = JSON.parse(hostSpeciesList);
    const immunogenSpeciesOptions = JSON.parse(immunogenSpeciesList);
    const heavyChainIsotypeOptions = JSON.parse(heavyChainIsotypes);
    const lightChainIsotypeOptions = JSON.parse(lightChainIsotypes);
    const clonalTypeOptions = JSON.parse(clonalTypes);

    const {
        Form,
        reset,
        setMeta,
        setFieldMeta,
        values,
        meta: { isValid, isSubmitting, isSubmitted, serverError }
    } = useForm({
        defaultValues: antibodyDetails,
        onSubmit: async (values) => {
            try {
                const url = `/action/api/antibody/${antibodyId}/details` + (values.publicationID ? `?publicationID=${values.publicationID}` : '');
                const updated = await http.post(url, values);
                setMeta({
                    isTouched: false,
                    serverError: null,
                });
                setAntibodyDetails(updated);
            } catch (error) {
                // a validation failure (HTTP 422) names the field; show its message on that field
                const fieldErrors = (error?.responseJSON?.fieldErrors || [])
                    .filter(e => e.field === 'abregistryIDs' || e.field === 'publicationID');
                if (fieldErrors.length > 0) {
                    fieldErrors.forEach(e => setFieldMeta(e.field, { error: e.message }));
                    setMeta({ serverError: null });
                } else {
                    setMeta({ serverError: error });
                }
                throw error;
            }
        },
    });

    const isPristine = useMemo(() => equal(values, antibodyDetails), [values, antibodyDetails]);
    const isNamePristine = useMemo(() => values.name === antibodyDetails.name, [values, antibodyDetails]);
    // a renamed antibody needs a publication (ZFIN-10333). The field's own check only runs once it is edited,
    // so an untouched, empty field has to block saving here.
    const isMissingNameChangePub = !isNamePristine && !(values.publicationID || '').trim();

    return (
        <Form>
            <FormGroup
                label='Name'
                field='name'
                id='name'
                validate={value => {
                    if (!value) {
                        return ' Unable to save antibody. Antibodies require a name';
                    }
                    return false;
                }}
            />

            {!isNamePristine &&
            <>
                <FormGroup
                    id={`${antibodyId}-pub-id`}
                    label='Publication for Name Change'
                    tag={PublicationInput}
                    field='publicationID'
                    // inputClassName='col-md-10'
                    // onChange={handlePubInputChange}
                    validate={value => {
                        // editing the field clears an error returned by the server
                        setFieldMeta('publicationID', { error: null });
                        if (!value || !value.trim()) {
                            return 'A publication ZDB ID is required for name changes';
                        }
                        return false;
                    }}
                    defaultPubs={DEFAULT_PUB_SUGGESTIONS}
                />
            </>
            }

            <FormGroup
                label='Antibody Registry ID'
                field='abregistryIDs'
                id='abregistryIDs'
                validate={() => {
                    // editing the field clears an error returned by the server
                    setFieldMeta('abregistryIDs', { error: null });
                    return false;
                }}
            />

            <FormGroup
                label='Host Organism'
                field='hostSpecies'
                id='hostSpecies'
                tag='select'
            >
                <option value='' />
                { hostSpeciesOptions.map(option => <option key={option}>{option}</option>)}
            </FormGroup>

            <FormGroup
                label='Immunogen Organism'
                field='immunogenSpecies'
                id='immunogenSpecies'
                tag='select'
            >
                <option value='' />
                { immunogenSpeciesOptions.map(option => <option key={option}>{option}</option>)}
            </FormGroup>

            <FormGroup
                label='Isotype Heavy Chain'
                field='heavyChainIsotype'
                id='heavyChainIsotype'
                tag='select'
            >
                <option value='' />
                { heavyChainIsotypeOptions.map(option => <option key={option}>{option}</option>)}
            </FormGroup>

            <FormGroup
                label='Isotype Light Chain'
                field='lightChainIsotype'
                id='lightChainIsotype'
                tag='select'
            >
                <option value='' />
                { lightChainIsotypeOptions.map(option => <option key={option}>{option}</option>)}
            </FormGroup>

            <FormGroup
                label='Type'
                field='clonalType'
                id='clonalType'
                tag='select'
            >
                <option value='' />
                { clonalTypeOptions.map(option => <option key={option}>{option}</option>)}
            </FormGroup>

            <div className='form-group row'>
                <div className='offset-md-2 col-md-10 horizontal-buttons'>
                    <button
                        type='button'
                        className='btn btn-outline-secondary'
                        disabled={isSubmitting || isPristine}
                        onClick={reset}
                    >
                        Reset
                    </button>

                    <LoadingButton
                        loading={isSubmitting}
                        type='submit'
                        className='btn btn-primary'
                        disabled={isSubmitting || isPristine || !isValid || isMissingNameChangePub}
                    >
                        Save
                    </LoadingButton>

                    {isMissingNameChangePub && <span className='text-danger'>A publication ZDB ID is required for name changes</span>}

                    {isSubmitted && isPristine && <span className='text-success'><i className='fas fa-check'/> Saved</span>}

                    {serverError && <span className='text-danger'>Update not saved. Try again later.</span>}
                </div>
            </div>
        </Form>
    );
};

AntibodyEditDetails.propTypes = {
    antibodyId: PropTypes.string,
    hostSpeciesList: PropTypes.string,
    immunogenSpeciesList: PropTypes.string,
    heavyChainIsotypes: PropTypes.string,
    lightChainIsotypes: PropTypes.string,
    clonalTypes: PropTypes.string,
};

export default AntibodyEditDetails;
