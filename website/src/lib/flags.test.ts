import { describe, expect, it } from 'vitest';

import { FLAGS } from './flags';
import { LOCALE_LABELS, LOCALES } from './locales';

describe('locale flags', () => {
    it('has an asset for every configured locale', () => {
        for (const locale of LOCALES) {
            const code = LOCALE_LABELS[locale].flag;
            expect(FLAGS[code], `missing flag asset for ${locale}`).toBeTypeOf('string');
        }
    });
});
