import { describe, expect, it } from 'vitest';

import { freshnessFrom } from './catalog-shared';

const now = Date.parse('2026-12-10T12:00:00Z');

describe('freshnessFrom', () => {
    it('marks the first recent release as new', () => {
        expect(freshnessFrom('2026-12-09T12:00:00Z', 1, now)).toBe('new');
    });

    it('marks later recent releases as updated', () => {
        expect(freshnessFrom('2026-12-09T12:00:00Z', 3, now)).toBe('updated');
    });

    it('hides badges for releases older than a week', () => {
        expect(freshnessFrom('2026-12-01T12:00:00Z', 1, now)).toBeNull();
    });

    it('hides badges for missing, invalid or future dates', () => {
        expect(freshnessFrom('', 1, now)).toBeNull();
        expect(freshnessFrom('not-a-date', 1, now)).toBeNull();
        expect(freshnessFrom('2026-12-11T12:00:00Z', 1, now)).toBeNull();
    });
});
