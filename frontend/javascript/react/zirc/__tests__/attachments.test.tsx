import { describe, it, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import { cleanup, screen, waitFor, fireEvent } from '@testing-library/react';
import { renderForm } from './renderHelpers';
import { isPreviewableImage } from '../schemaForm/renderers/AttachmentsRenderer';

/**
 * Per-bucket accepted file types on the attachments widget
 * (ZFIN-10413 gel images, ZFIN-10417 chromatograms).
 *
 * The four buckets are the same widget differing only by uischema options, so
 * these drive a real <JsonForms> with the options the server publishes from
 * ZircAttachmentKind. The renderer's `accept` attribute and helper text must
 * follow that list, and a wrong file type must be refused before any upload
 * request goes out — renderHelpers' fetch stub throws on any non-vocabulary
 * URL, so an attempted upload fails the test rather than passing quietly.
 */

afterEach(() => {
    cleanup();
});

const IMAGE_EXTENSIONS = ['tif', 'tiff', 'jpg', 'jpeg', 'png', 'gif', 'pdf'];
const TRACE_EXTENSIONS = ['abi', 'ab1', 'scf', 'fa', 'txt', 'docx'];

/** Mirrors the attachments schema property the server emits. */
const attachmentsSchema = {
    type: 'object',
    properties: {
        attachments: {
            type: 'array',
            title: 'Attachments',
            maxItems: 10,
            items: { type: 'object', properties: { id: { type: 'number' } } },
        },
    },
};

const bucket = (label: string, acceptedExtensions?: string[]) => ({
    type: 'VerticalLayout',
    elements: [{
        type: 'Control',
        scope: '#/properties/attachments',
        options: {
            widget: 'attachmentsList',
            managesOwnPersistence: true,
            label,
            ...(acceptedExtensions ? { acceptedExtensions } : {}),
        },
    }],
});

/** The bucket's file input; assayId is what enables it. */
function renderBucket(label: string, acceptedExtensions?: string[]) {
    const h = renderForm({
        schema: attachmentsSchema,
        uischema: bucket(label, acceptedExtensions),
        data: { attachments: [] },
        config: { assayId: 42 },
    });
    const input = document.querySelector('input[type="file"]') as HTMLInputElement;
    assert.ok(input, 'expected a file input');
    return { h, input };
}

/**
 * Put a File on the input and fire change. jsdom's `files` is read-only, so
 * it has to be redefined rather than assigned.
 */
function pick(input: HTMLInputElement, filename: string) {
    const file = new File(['x'], filename, { type: 'application/octet-stream' });
    Object.defineProperty(input, 'files', { value: [file], configurable: true });
    fireEvent.change(input);
}

describe('attachments bucket accepted file types', () => {
    it('publishes the chromatogram trace formats to the file picker', () => {
        const { h, input } = renderBucket('Chromatograms', TRACE_EXTENSIONS);

        assert.equal(input.getAttribute('accept'), '.abi,.ab1,.scf,.fa,.txt,.docx');
        assert.ok(
            screen.getByText('Accepted file types: .abi, .ab1, .scf, .fa, .txt, .docx'),
            'expected helper text naming the accepted extensions',
        );
        h.cleanupFetch();
    });

    it('publishes the gel-image formats to the file picker', () => {
        const { h, input } = renderBucket('Annotated gel images', IMAGE_EXTENSIONS);

        assert.equal(input.getAttribute('accept'), '.tif,.tiff,.jpg,.jpeg,.png,.gif,.pdf');
        assert.ok(
            screen.getByText('Accepted file types: .tif, .tiff, .jpg, .jpeg, .png, .gif, .pdf'),
            'expected helper text naming the accepted extensions',
        );
        h.cleanupFetch();
    });

    /**
     * The melt-curve bucket ships no acceptedExtensions, so it must leave the
     * picker unfiltered rather than emit an empty accept that filters
     * everything out.
     */
    it('leaves an unrestricted bucket unfiltered and unlabelled', () => {
        const { h, input } = renderBucket('Annotated melt curve files');

        assert.equal(input.getAttribute('accept'), null);
        assert.equal(screen.queryByText(/Accepted file types:/), null);
        h.cleanupFetch();
    });

    /**
     * `accept` only filters the picker's default view — "All files" and
     * drag-and-drop both get past it — so the renderer must refuse the file
     * itself, naming what it wanted.
     */
    it('refuses a gel image dropped into the chromatogram bucket', async () => {
        const { h, input } = renderBucket('Chromatograms', TRACE_EXTENSIONS);

        pick(input, 'gel.png');

        await waitFor(() => {
            assert.ok(
                screen.getByRole('alert').textContent?.includes(
                    'gel.png is not an accepted file type',
                ),
                'expected the rejection to name the offending file',
            );
        });
        assert.ok(
            screen.getByRole('alert').textContent?.includes(
                'Accepted: .abi, .ab1, .scf, .fa, .txt, .docx',
            ),
            'expected the rejection to name the accepted types',
        );
        // Cleared so the same name can be re-picked after the curator converts it.
        assert.equal(input.value, '');
        h.cleanupFetch();
    });

    it('refuses a trace file dropped into the gel-image bucket', async () => {
        const { h, input } = renderBucket('Annotated gel images', IMAGE_EXTENSIONS);

        pick(input, 'trace.ab1');

        await waitFor(() => {
            assert.ok(
                screen.getByRole('alert').textContent?.includes(
                    'trace.ab1 is not an accepted file type',
                ),
                'expected the rejection to name the offending file',
            );
        });
        h.cleanupFetch();
    });

    /** A curator's file off a Windows box may well be uppercase. */
    it('accepts a correct file whose extension is uppercase', async () => {
        const { h, input } = renderBucket('Chromatograms', TRACE_EXTENSIONS);

        pick(input, 'TRACE.AB1');

        // No rejection: the extension check is case-insensitive. The upload
        // itself would hit the stubbed fetch, so only the absence of the
        // client-side refusal is asserted here.
        await waitFor(() => {
            const alert = screen.queryByRole('alert');
            assert.equal(
                alert?.textContent?.includes('is not an accepted file type') ?? false,
                false,
                'uppercase extension should not be refused',
            );
        });
        h.cleanupFetch();
    });

    /** No extension means we cannot show it matches, so it is refused. */
    it('refuses a file with no extension in a restricted bucket', async () => {
        const { h, input } = renderBucket('Annotated gel images', IMAGE_EXTENSIONS);

        pick(input, 'README');

        await waitFor(() => {
            assert.ok(
                screen.getByRole('alert').textContent?.includes(
                    'README is not an accepted file type',
                ),
                'expected a file with no extension to be refused',
            );
        });
        h.cleanupFetch();
    });
});

/**
 * Phenotype image thumbnails (ZFIN-10635). Files the browser can draw get an
 * <img> of the attachment's content URL, linking to the full image; anything
 * else, and every assay bucket, keeps the plain filename list.
 */
describe('phenotype image thumbnails', () => {
    const file = (id: number, originalFilename: string, contentType: string | null) => ({
        id, originalFilename, contentType, fileSize: 2048,
    });

    const imagesUischema = (owner?: string) => ({
        type: 'VerticalLayout',
        elements: [{
            type: 'Control',
            scope: '#/properties/attachments',
            options: {
                widget: 'attachmentsList',
                managesOwnPersistence: true,
                label: 'Phenotype images',
                ...(owner ? { owner } : {}),
            },
        }],
    });

    function renderImages(files: unknown[], opts: { owner?: string; config: Record<string, unknown> }) {
        return renderForm({
            schema: attachmentsSchema,
            uischema: imagesUischema(opts.owner),
            data: { attachments: files },
            config: opts.config,
        });
    }

    it('shows a thumbnail of a phenotype image, linking to the full image', () => {
        const h = renderImages([file(7, 'fin.png', 'image/png')],
            { owner: 'phenotype', config: { phenotypeId: 3 } });

        const img = screen.getByRole('img', { name: 'Preview of fin.png' }) as HTMLImageElement;
        assert.equal(img.getAttribute('src'), '/action/api/zirc/phenotypes/attachments/7/content');
        assert.equal(img.closest('a')?.getAttribute('href'), '/action/api/zirc/phenotypes/attachments/7/content');
        // the filename link is still there
        assert.ok(screen.getByRole('link', { name: 'fin.png' }));
        h.cleanupFetch();
    });

    it('shows no thumbnail for a file the browser cannot draw', () => {
        const h = renderImages([file(8, 'stack.tif', 'image/tiff'), file(9, 'notes.pdf', 'application/pdf')],
            { owner: 'phenotype', config: { phenotypeId: 3 } });

        assert.equal(screen.queryByRole('img'), null);
        assert.ok(screen.getByRole('link', { name: 'stack.tif' }));
        assert.ok(screen.getByRole('link', { name: 'notes.pdf' }));
        h.cleanupFetch();
    });

    it('shows no thumbnails on an assay bucket', () => {
        const h = renderImages([file(10, 'gel.png', 'image/png')], { config: { assayId: 42 } });

        assert.equal(screen.queryByRole('img'), null);
        assert.ok(screen.getByRole('link', { name: 'gel.png' }));
        h.cleanupFetch();
    });

    it('shows the thumbnail in the read-only view too', () => {
        const h = renderImages([file(11, 'eye.jpg', 'image/jpeg')],
            { owner: 'phenotype', config: { phenotypeId: 3, readonly: true } });

        const img = screen.getByRole('img', { name: 'Preview of eye.jpg' });
        assert.equal(img.getAttribute('src'), '/action/api/zirc/phenotypes/attachments/11/content');
        assert.equal(screen.queryByRole('button', { name: 'Delete' }), null);
        h.cleanupFetch();
    });

    it('drops a thumbnail the browser fails to load, keeping the filename link', async () => {
        const h = renderImages([file(12, 'odd.png', 'image/png')],
            { owner: 'phenotype', config: { phenotypeId: 3 } });

        fireEvent.error(screen.getByRole('img', { name: 'Preview of odd.png' }));

        await waitFor(() => assert.equal(screen.queryByRole('img'), null));
        assert.ok(screen.getByRole('link', { name: 'odd.png' }));
        h.cleanupFetch();
    });

    it('decides by extension when the stored content type is missing or generic', () => {
        assert.equal(isPreviewableImage(file(1, 'FIN.JPG', null)), true);
        assert.equal(isPreviewableImage(file(1, 'fin.png', 'application/octet-stream')), true);
        assert.equal(isPreviewableImage(file(1, 'fin.tiff', null)), false);
        assert.equal(isPreviewableImage(file(1, 'fin.png', 'image/tiff')), false);
        assert.equal(isPreviewableImage(file(1, 'fin', null)), false);
    });
});
