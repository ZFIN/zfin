import { describe, it, beforeEach } from 'node:test';
import assert from 'node:assert/strict';
import { syncMutationNav, syncSubmissionTitle, type MutationNavEntry } from '../pageChrome';

/**
 * The left nav and the title are rendered by the JSP, so the page keeps them
 * current itself (ZFIN-10673). The markup is what dataPage.tag /
 * navigationItem.tag emit: top-level items, and under "Mutations" one pl-4
 * item per mutation followed by its pl-5 groups.
 */

const IP = { abbreviation: 'IP', displayName: 'In Progress', cssClass: 'badge-warning' };
const C = { abbreviation: 'C', displayName: 'Complete', cssClass: 'badge-success' };

function item(href: string, text: string, cls = '', badge = '') {
    return `<li class="nav-item ${cls}" role="presentation"><a class="nav-link pr-2" href="${href}">${badge}<span class="nav-text">${text}</span></a></li>`;
}

beforeEach(() => {
    document.body.innerHTML = `
        <div class="data-page-nav-container"><ul class="nav">
          ${item('#overview', 'Overview')}
          ${item('#mutations', 'Mutations')}
          ${item('#mutation-1', 'Mutation 1', 'pl-4', '<span class="mr-2"><span class="badge badge-danger">M</span></span>')}
          ${item('#mutation-1-genes', 'Genes', 'pl-5', '<span class="mr-2"><span class="badge badge-danger">M</span></span>')}
          ${item('#linked-features', 'Linked Features')}
        </ul></div>
        <h1 data-ls-title>New Line Submission</h1>`;
});

function navTexts() {
    return Array.from(document.querySelectorAll('.data-page-nav-container li')).map((li) => {
        const badge = li.querySelector('.badge')?.textContent;
        const text = li.querySelector('.nav-text')?.textContent;
        return badge ? `${badge} ${text}` : text;
    });
}

const twoMutations: MutationNavEntry[] = [
    { title: 'Mutation 1', href: '#mutation-1', status: IP, groups: [
        { title: 'General', href: '#mutation-1-general', status: C },
        { title: 'Genes', href: '#mutation-1-genes', status: IP },
    ] },
    { title: 'Mutation 2', href: '#mutation-2', status: C, groups: [
        { title: 'General', href: '#mutation-2-general', status: null },
    ] },
];

describe('syncMutationNav', () => {
    it('replaces the items under Mutations and leaves the other sections alone', () => {
        syncMutationNav(twoMutations);
        assert.deepEqual(navTexts(), [
            'Overview', 'Mutations',
            'IP Mutation 1', 'C General', 'IP Genes',
            'C Mutation 2', 'General',
            'Linked Features',
        ]);
    });

    it('builds links and indentation the way the tags do', () => {
        syncMutationNav(twoMutations);
        const genes = document.querySelector('a[href="#mutation-1-genes"]')!;
        assert.equal(genes.className, 'nav-link pr-2');
        assert.ok(genes.closest('li')!.classList.contains('pl-5'));
        assert.ok(document.querySelector('a[href="#mutation-2"]')!.closest('li')!.classList.contains('pl-4'));
        assert.equal(genes.querySelector('.badge')!.className, 'badge badge-warning');
    });

    it('adds the items on a page that had no mutations yet', () => {
        document.querySelectorAll('li.pl-4, li.pl-5').forEach((li) => li.remove());
        syncMutationNav(twoMutations.slice(0, 1));
        assert.deepEqual(navTexts(), [
            'Overview', 'Mutations', 'IP Mutation 1', 'C General', 'IP Genes', 'Linked Features',
        ]);
    });

    it('removes them all when there are no mutations', () => {
        syncMutationNav([]);
        assert.deepEqual(navTexts(), ['Overview', 'Mutations', 'Linked Features']);
    });

    it('does nothing without a payload nav', () => {
        syncMutationNav(undefined);
        assert.equal(navTexts().length, 5);
    });
});

describe('syncSubmissionTitle', () => {
    it('shows the line name once there is one', () => {
        syncSubmissionTitle({ zdbID: 'ZDB-ZLSUB-1', name: 'tg(abc)' });
        assert.equal(document.querySelector('h1')!.textContent, 'tg(abc)');
    });

    it('falls back to the ZDB ID', () => {
        syncSubmissionTitle({ zdbID: 'ZDB-ZLSUB-1', name: null });
        assert.equal(document.querySelector('h1')!.textContent, 'ZDB-ZLSUB-1');
    });

    it('leaves the title alone before the row exists', () => {
        syncSubmissionTitle(null);
        assert.equal(document.querySelector('h1')!.textContent, 'New Line Submission');
    });
});
