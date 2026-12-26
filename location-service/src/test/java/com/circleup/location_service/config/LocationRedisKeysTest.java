package com.circleup.location_service.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class LocationRedisKeysTest {

    private static final UUID GROUP = UUID.fromString("11111111-1111-1111-1111-111111111111");
    private static final UUID USER = UUID.fromString("22222222-2222-2222-2222-222222222222");

    @Test
    void keysUseTheLocationNamespace() {
        assertThat(LocationRedisKeys.session(GROUP, USER))
                .isEqualTo("location:session:11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222");
        assertThat(LocationRedisKeys.liveLocation(GROUP, USER))
                .isEqualTo("location:live:11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222");
        assertThat(LocationRedisKeys.stopped(GROUP, USER))
                .isEqualTo("location:stopped:11111111-1111-1111-1111-111111111111:22222222-2222-2222-2222-222222222222");
        assertThat(LocationRedisKeys.groupSharing(GROUP))
                .isEqualTo("location:group:11111111-1111-1111-1111-111111111111:sharing");
        assertThat(LocationRedisKeys.pin(USER))
                .isEqualTo("location:pin:22222222-2222-2222-2222-222222222222");
        assertThat(LocationRedisKeys.groupPins(GROUP))
                .isEqualTo("location:group:11111111-1111-1111-1111-111111111111:pins");
        assertThat(LocationRedisKeys.publishThrottle(USER))
                .isEqualTo("location:publish-throttle:22222222-2222-2222-2222-222222222222");
    }

    @Test
    void pinsExpireAfter24Hours() {
        assertThat(LocationRedisKeys.PIN_TTL).isEqualTo(Duration.ofHours(24));
    }
}
