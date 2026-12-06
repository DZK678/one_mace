package com.dzk678.itemlimiter.tracking;

import com.mojang.authlib.GameProfile;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuditServiceTest {
    private static final GameProfile HOST = new GameProfile(UUID.randomUUID(), "Host");

    @Test
    void staleSingleplayerHostFilesAreSkipped() {
        assertTrue(AuditService.isStaleHostFile(HOST, UUID.randomUUID(), "host"), "same name, other UUID: stale");
        assertFalse(AuditService.isStaleHostFile(HOST, HOST.getId(), "Host"), "the host's own file");
        assertFalse(AuditService.isStaleHostFile(HOST, UUID.randomUUID(), "Alex"));
        assertFalse(AuditService.isStaleHostFile(HOST, UUID.randomUUID(), null), "unknown name");
        assertFalse(AuditService.isStaleHostFile(null, UUID.randomUUID(), "Host"), "dedicated server");
    }
}
