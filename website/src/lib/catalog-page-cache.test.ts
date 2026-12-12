import { describe, expect, it, vi } from 'vitest';

import { visiblePageCache } from './catalog-page-cache';

describe('visiblePageCache', () => {
    it('never retains earlier pages after 100 transitions through a large catalog', () => {
        const entries = Array.from({ length: 1_000 }, (_, id) => ({ id }));
        let cache = new Map<(typeof entries)[number], object>();
        for (let page = 0; page < 100; page += 1) {
            const visible = entries.slice(page * 9, page * 9 + 9);
            cache = visiblePageCache(cache, visible, (entry) => ({ id: entry.id }));
            expect(cache.size).toBe(9);
            expect([...cache.keys()]).toEqual(visible);
        }
    });

    it('reuses overlapping entries while honoring a different display order', () => {
        const nodes = new Map([[1, { id: 1 }], [2, { id: 2 }], [3, { id: 3 }]]);
        const create = vi.fn((id: number) => ({ id }));
        const next = visiblePageCache(nodes, [3, 2, 4], create);
        expect(next.get(3)).toBe(nodes.get(3));
        expect(next.get(2)).toBe(nodes.get(2));
        expect([...next.keys()]).toEqual([3, 2, 4]);
        expect(next.has(1)).toBe(false);
        expect(create).toHaveBeenCalledExactlyOnceWith(4);
    });

    it('shrinks from 72 entries to 9 and releases the whole cache for empty results', () => {
        const entries = Array.from({ length: 72 }, (_, id) => id);
        const large = visiblePageCache(new Map<number, object>(), entries, (id) => ({ id }));
        const small = visiblePageCache(large, entries.slice(0, 9), () => {
            throw new Error('Existing visible nodes must be reused');
        });
        expect(large.size).toBe(72);
        expect(small.size).toBe(9);
        expect(small.get(0)).toBe(large.get(0));
        expect(visiblePageCache(small, [], () => ({})).size).toBe(0);
    });

    it('does not reuse nodes from an older snapshot that happens to have the same item ID', () => {
        const oldEntry = { id: 'chatx', version: '1.0.0' };
        const newEntry = { id: 'chatx', version: '2.0.0' };
        const oldNode = { download: 'old.jar' };
        const newNode = { download: 'new.jar' };
        const next = visiblePageCache(new Map([[oldEntry, oldNode]]), [newEntry], () => newNode);
        expect(next.size).toBe(1);
        expect(next.get(newEntry)).toBe(newNode);
        expect(next.has(oldEntry)).toBe(false);
    });
});
