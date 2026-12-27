package com.aurora.client.render;

import com.aurora.client.mixin.GlTextureMipCacheMixin;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class GlTextureMipCacheTest {
    @Test
    void returningFromIrisForcesBothMipParametersEvenWhenTheRequestedRangeIsUnchanged() {
        GlTextureMipCache cache = new GlTextureMipCacheMixin() {};
        assertTrue(cache.aurora$updateBaseMip(0, 0));
        assertTrue(cache.aurora$updateMaxMip(4, 0));
        assertFalse(cache.aurora$updateBaseMip(0, 0));
        assertFalse(cache.aurora$updateMaxMip(4, 0));

        assertTrue(cache.aurora$updateMaxMip(4, 1));
        assertTrue(cache.aurora$updateBaseMip(0, 1));
        assertFalse(cache.aurora$updateMaxMip(4, 1));
        assertTrue(cache.aurora$updateBaseMip(0, 2));
        assertTrue(cache.aurora$updateMaxMip(4, 2));
    }
}
