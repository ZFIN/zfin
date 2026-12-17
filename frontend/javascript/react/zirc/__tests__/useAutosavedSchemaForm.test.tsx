import { describe, it, afterEach } from 'node:test';
import assert from 'node:assert/strict';
import * as React from 'react';
import { act, cleanup, render, waitFor } from '@testing-library/react';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { useAutosavedSchemaForm } from '../schemaForm/useAutosavedSchemaForm';
import { FormFor } from '../api/formHelpers';

/**
 * Regression coverage: collapsing a card ("Collapse") right after typing used to
 * unmount the editor before the 800ms autosave debounce fired, silently
 * discarding the edit — see useAutosavedSchemaForm.ts's unmount-flush
 * effect. These tests drive the hook directly (no JsonForms, no
 * schema-driven renderers) since the bug lives in the hook's own effect
 * lifecycle, not in any particular field widget.
 */

afterEach(() => {
    cleanup();
});

type Entity = { id: number; additionalInfo: string };

/** No Controls flagged, so every path autosaves and none refresh the parent. */
const PLAIN_UI_SCHEMA = { type: 'VerticalLayout', elements: [] };

type PatchCall = { url: string; body: { path: string; value: unknown }; keepalive?: boolean };

function installFetchStub(patches: PatchCall[]): () => void {
    const original = globalThis.fetch;
    globalThis.fetch = (async (input: RequestInfo | URL, init?: RequestInit) => {
        const url = String(input);
        const method = (init?.method ?? 'GET').toUpperCase();
        if (method === 'GET' && /\/test\/form-schema$/.test(url)) {
            return new Response(
                JSON.stringify({ schema: { type: 'object', properties: {} }, uiSchema: PLAIN_UI_SCHEMA }),
                { status: 200, headers: { 'Content-Type': 'application/json' } },
            );
        }
        if (method === 'PATCH') {
            const body = JSON.parse(String(init?.body ?? '{}'));
            patches.push({ url, body, keepalive: init?.keepalive });
            return new Response(JSON.stringify({}), {
                status: 200,
                headers: { 'Content-Type': 'application/json' },
            });
        }
        throw new Error(`unexpected fetch in test: ${method} ${url}`);
    }) as typeof globalThis.fetch;
    return () => { globalThis.fetch = original; };
}

/** Exposes the hook's formData/setFormData/status to the test outside of React render. */
type Handle = {
    setFormData: React.Dispatch<React.SetStateAction<FormFor<Entity> | null>> | null;
    formData: FormFor<Entity> | null;
    status: string;
};

function Harness(props: { entity: Entity; onSaved: () => void; onRefreshParent: () => void; handle: Handle }) {
    const { formData, setFormData, status } = useAutosavedSchemaForm<Entity>({
        entity: props.entity,
        entityId: props.entity.id,
        schemaQueryKey: 'test-schema',
        schemaEndpoint: '/test/form-schema',
        patchEndpointFor: (id) => `/test/${id}`,
        onSaved: props.onSaved,
        onRefreshParent: props.onRefreshParent,
    });
    props.handle.setFormData = formData == null ? null : setFormData;
    props.handle.formData = formData;
    props.handle.status = status;
    return null;
}

function renderHarness(entity: Entity, onSaved: () => void, onRefreshParent: () => void) {
    const queryClient = new QueryClient({ defaultOptions: { queries: { retry: false, gcTime: 0 } } });
    const handle: Handle = { setFormData: null, formData: null, status: 'idle' };
    const tree = (e: Entity) => (
        <QueryClientProvider client={queryClient}>
            <Harness entity={e} onSaved={onSaved} onRefreshParent={onRefreshParent} handle={handle} />
        </QueryClientProvider>
    );
    const result = render(tree(entity));
    // Stands in for a background refetch landing with a newer (or staler)
    // server copy while this editor stays mounted.
    const serverResponds = (e: Entity) => act(() => { result.rerender(tree(e)); });
    return { ...result, handle, serverResponds };
}

describe('useAutosavedSchemaForm unmount flush', () => {
    it('flushes a pending debounced edit instead of discarding it when the editor unmounts', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);
        let savedCalls = 0;

        const { handle, unmount } = renderHarness(
            { id: 1, additionalInfo: 'old value' },
            () => { savedCalls += 1; },
            () => { throw new Error('refreshesParent was not flagged; onRefreshParent should not fire'); },
        );

        await waitFor(() => assert.ok(handle.setFormData, 'expected the seed effect to populate formData'));

        // Edit the field, then immediately collapse the card — well inside the
        // 800ms debounce window, which is exactly the sequence the bug report
        // described ("fill in Additional Info... click Done").
        act(() => {
            handle.setFormData!((prev) => ({ ...(prev as FormFor<Entity>), additionalInfo: 'new value' }));
        });
        unmount();

        await waitFor(() => assert.equal(patches.length, 1, 'expected the flushed PATCH to have gone out'));
        assert.equal(patches[0].url, '/action/api/zirc/test/1');
        assert.deepEqual(patches[0].body, { path: '/additionalInfo', value: 'new value' });
        await waitFor(() => assert.equal(savedCalls, 1, 'expected onSaved to fire so the entity cache gets invalidated'));

        restoreFetch();
    });

    it('does not fire a stray PATCH on unmount when nothing changed', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);

        const { handle, unmount } = renderHarness(
            { id: 2, additionalInfo: 'unchanged' },
            () => { throw new Error('onSaved should not fire when nothing changed'); },
            () => { throw new Error('onRefreshParent should not fire when nothing changed'); },
        );

        await waitFor(() => assert.ok(handle.setFormData));
        unmount();

        // Give any errant async work a turn before asserting the negative.
        await new Promise((resolve) => setTimeout(resolve, 50));
        assert.equal(patches.length, 0);

        restoreFetch();
    });

    it('calls onSaved after an ordinary (non-unmount) autosave completes', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);
        let savedCalls = 0;

        const { handle } = renderHarness(
            { id: 3, additionalInfo: 'old value' },
            () => { savedCalls += 1; },
            () => { throw new Error('refreshesParent was not flagged; onRefreshParent should not fire'); },
        );

        await waitFor(() => assert.ok(handle.setFormData));
        act(() => {
            handle.setFormData!((prev) => ({ ...(prev as FormFor<Entity>), additionalInfo: 'new value' }));
        });

        // Real timers: the debounce is a plain setTimeout (AUTOSAVE_DEBOUNCE_MS
        // = 800), same rationale as widgets.test.tsx's dismissal test — faking
        // timers here would deadlock waitFor's own polling.
        await waitFor(() => assert.equal(patches.length, 1), { timeout: 4000, interval: 100 });
        await waitFor(() => assert.equal(savedCalls, 1), { timeout: 4000, interval: 100 });

        restoreFetch();
    });
});

/**
 * Regression coverage for ZFIN-10408. Invalidating the entity's query (the
 * ZFIN-10413 half) makes the cache correct but does not repaint the form:
 * reopening a card remounts the hook, React Query replays the cached
 * pre-edit response synchronously, and the one-shot seed effect refuses to
 * run again because formData is already non-null. Amy Singer's report is the
 * observable shape of that — the expected-product boxes looked empty until
 * the default 5-minute gcTime dropped the entry and a mount finally had to
 * wait on the network.
 */
describe('useAutosavedSchemaForm re-seed from a later server response', () => {
    it('adopts a newer server copy when this mount has saved nothing', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);

        const { handle, serverResponds } = renderHarness(
            // What the stale cache replays on reopening the card.
            { id: 4, additionalInfo: '' },
            () => { throw new Error('onSaved should not fire; nothing is saved in this test'); },
            () => { throw new Error('onRefreshParent should not fire'); },
        );

        await waitFor(() => assert.ok(handle.setFormData, 'expected the seed effect to populate formData'));
        assert.equal((handle.formData as Entity).additionalInfo, '', 'seeded from the stale copy');

        // The background refetch lands with what was actually persisted.
        serverResponds({ id: 4, additionalInfo: '300' });

        await waitFor(() => assert.equal(
            (handle.formData as Entity).additionalInfo, '300',
            'expected the form to re-seed from the newer server response',
        ));

        // Re-seeding must not look like a user edit, or it would PATCH back.
        await new Promise((resolve) => setTimeout(resolve, 1000));
        assert.equal(patches.length, 0, 'a re-seed must not trigger an autosave');

        restoreFetch();
    });

    it('does not revert an edit already saved in this mount', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);

        const { handle, serverResponds } = renderHarness(
            { id: 5, additionalInfo: 'old value' },
            () => {},
            () => { throw new Error('onRefreshParent should not fire'); },
        );

        await waitFor(() => assert.ok(handle.setFormData));
        act(() => {
            handle.setFormData!((prev) => ({ ...(prev as FormFor<Entity>), additionalInfo: 'typed by curator' }));
        });
        await waitFor(() => assert.equal(patches.length, 1), { timeout: 4000, interval: 100 });

        // A refetch issued before that PATCH now lands carrying the pre-edit
        // value. Adopting it would wipe the curator's saved text on screen.
        serverResponds({ id: 5, additionalInfo: 'old value' });

        await new Promise((resolve) => setTimeout(resolve, 200));
        assert.equal(
            (handle.formData as Entity).additionalInfo, 'typed by curator',
            'a stale refetch must not revert an edit saved in this mount',
        );

        restoreFetch();
    });
});

/**
 * ZFIN-10670: leaving the page (Logout, a nav link, closing the tab) inside
 * the 800ms debounce lost the edit. Nothing unmounts on a page change, so the
 * unmount flush above never ran; the page went away with the timer pending.
 * The hook now sends what is outstanding on pagehide, with keepalive.
 */
describe('useAutosavedSchemaForm page-leave flush', () => {
    const leavePage = () => act(() => { window.dispatchEvent(new window.Event('pagehide')); });

    it('sends a pending edit with keepalive when the page is left', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);

        const { handle } = renderHarness(
            { id: 6, additionalInfo: 'old value' },
            () => {},
            () => { throw new Error('onRefreshParent should not fire'); },
        );

        await waitFor(() => assert.ok(handle.setFormData));
        act(() => {
            handle.setFormData!((prev) => ({ ...(prev as FormFor<Entity>), additionalInfo: 'new value' }));
        });
        leavePage();

        // Straight away, not after the debounce: the page is going.
        await waitFor(() => assert.equal(patches.length, 1), { timeout: 300, interval: 10 });
        assert.equal(patches[0].url, '/action/api/zirc/test/6');
        assert.deepEqual(patches[0].body, { path: '/additionalInfo', value: 'new value' });
        assert.equal(patches[0].keepalive, true, 'without keepalive the browser cancels it with the page');

        // If the page survives (back/forward cache), the debounced save must
        // not send the same change a second time.
        await new Promise((resolve) => setTimeout(resolve, 1200));
        assert.equal(patches.length, 1);

        restoreFetch();
    });

    it('sends nothing on page leave when everything is saved', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);

        const { handle } = renderHarness(
            { id: 7, additionalInfo: 'unchanged' },
            () => {},
            () => {},
        );

        await waitFor(() => assert.ok(handle.setFormData));
        leavePage();

        await new Promise((resolve) => setTimeout(resolve, 50));
        assert.equal(patches.length, 0);

        restoreFetch();
    });

    it('stops listening once the editor is gone', async () => {
        const patches: PatchCall[] = [];
        const restoreFetch = installFetchStub(patches);

        const { handle, unmount } = renderHarness(
            { id: 8, additionalInfo: 'old value' },
            () => {},
            () => {},
        );

        await waitFor(() => assert.ok(handle.setFormData));
        act(() => {
            handle.setFormData!((prev) => ({ ...(prev as FormFor<Entity>), additionalInfo: 'new value' }));
        });
        unmount();
        // The unmount flush sends it once...
        await waitFor(() => assert.equal(patches.length, 1));
        // ...and a later page leave must not send it again from a dead editor.
        leavePage();
        await new Promise((resolve) => setTimeout(resolve, 50));
        assert.equal(patches.length, 1);

        restoreFetch();
    });
});
