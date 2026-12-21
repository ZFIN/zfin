import * as React from 'react';

/**
 * Run {@code flush} when the page is being left (ZFIN-10670).
 *
 * The autosave waits AUTOSAVE_DEBOUNCE_MS after the last edit before it
 * PATCHes. Collapsing a card is covered by the editor's unmount flush, but
 * leaving the page (Logout, a nav link, closing the tab) unmounts nothing:
 * the page is torn down and the pending timer with it, so an edit made in the
 * last 800 ms never reached the server.
 *
 * {@code pagehide} is the event that fires reliably on every way of leaving,
 * including mobile and the back/forward cache; {@code beforeunload} does not.
 * The flush has to send its requests with {@code keepalive}, or the browser
 * cancels them along with the page.
 *
 * The callback is read through a ref, so callers can pass a fresh closure
 * every render without re-registering the listener.
 */
export function useFlushOnPageHide(flush: () => void): void {
    const flushRef = React.useRef(flush);
    flushRef.current = flush;
    React.useEffect(() => {
        const onPageHide = () => flushRef.current();
        window.addEventListener('pagehide', onPageHide);
        return () => window.removeEventListener('pagehide', onPageHide);
    }, []);
}
