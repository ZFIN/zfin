import type { FieldStatus } from './components/StatusBadge';

/**
 * Keeps the server-rendered parts of the submission page (the JSP's left nav
 * and title) in step with what React knows (ZFIN-10673).
 *
 * The nav is rendered by dataPage.tag / navigationItem.tag at page load, so it
 * used to go stale: badges did not follow a save or a comment, mutations added
 * since the load were missing, and a brand-new submission never got any.
 */

/** One left-nav entry, as the server sends it in the status payload's mutationNav. */
export type NavEntry = {
    title: string;
    href: string;
    status?: FieldStatus | null;
};

export type MutationNavEntry = NavEntry & { groups: NavEntry[] };

/** Same markup navigationItem.tag emits for an item, with the given padding class. */
function navItem(doc: Document, entry: NavEntry, padding: string): HTMLLIElement {
    const li = doc.createElement('li');
    li.className = `nav-item ${padding}`;
    li.setAttribute('role', 'presentation');
    const a = doc.createElement('a');
    a.className = 'nav-link pr-2';
    a.setAttribute('href', entry.href);
    if (entry.status) {
        const slot = doc.createElement('span');
        slot.className = 'mr-2';
        const badge = doc.createElement('span');
        badge.className = `badge ${entry.status.cssClass}`;
        badge.title = entry.status.displayName;
        badge.textContent = entry.status.abbreviation;
        slot.appendChild(badge);
        a.appendChild(slot);
    }
    const text = doc.createElement('span');
    text.className = 'nav-text';
    text.textContent = entry.title;
    a.appendChild(text);
    li.appendChild(a);
    return li;
}

/**
 * Replace the nav items under "Mutations" (the indented pl-4 / pl-5 items
 * right after it) with ones built from {@code mutations}. Does nothing when
 * the payload has no nav or the page has no Mutations item.
 */
export function syncMutationNav(
    mutations: MutationNavEntry[] | undefined,
    root: ParentNode = document,
): void {
    if (!mutations) {return;}
    const nav = root.querySelector('.data-page-nav-container');
    const anchor = nav?.querySelector('a.nav-link[href="#mutations"]');
    const parentItem = anchor?.closest('li');
    if (!parentItem || !parentItem.parentNode) {return;}

    let next = parentItem.nextElementSibling;
    while (next && (next.classList.contains('pl-4') || next.classList.contains('pl-5'))) {
        const remove = next;
        next = next.nextElementSibling;
        remove.remove();
    }

    const doc = parentItem.ownerDocument;
    let after: Element = parentItem;
    for (const mutation of mutations) {
        const items = [navItem(doc, mutation, 'pl-4'),
            ...mutation.groups.map((g) => navItem(doc, g, 'pl-5'))];
        for (const item of items) {
            after.after(item);
            after = item;
        }
    }

    // Bootstrap's scrollspy caches the nav's targets; let it see the new links.
    const $ = (window as unknown as { $?: (s: unknown) => { scrollspy?: (cmd: string) => void } }).$;
    try {
        $?.('body').scrollspy?.('refresh');
    } catch {
        // No scrollspy on this page; nothing to refresh.
    }
}

/**
 * Set every element marked {@code data-ls-title} to the submission's label
 * (its name, else its ZDB ID), as the submission page's JSP prints it. On a
 * new submission that replaces "New Line Submission" once the row exists.
 */
export function syncSubmissionTitle(
    submission: { name?: string | null; zdbID?: string | null } | null,
    root: ParentNode = document,
): void {
    const label = submission?.name?.trim() ? submission.name : submission?.zdbID;
    if (!label) {return;}
    root.querySelectorAll<HTMLElement>('[data-ls-title]').forEach((el) => {
        el.textContent = label;
    });
}
