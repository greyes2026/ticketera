package com.ticketera.eventos.catalog;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.ApplicationConversionService;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.boot.test.context.ConfigDataApplicationContextInitializer;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class CatalogCacheSettingsTest {

    // Igual que en la aplicación: el conversor de Boot interpreta valores como "15m".
    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withInitializer(context -> context.getBeanFactory()
                    .setConversionService(ApplicationConversionService.getSharedInstance()))
            .withInitializer(new ConfigDataApplicationContextInitializer())
            .withUserConfiguration(CatalogCacheSettings.class);

    @Test
    void applicationDefaultsEnableCacheWithFifteenMinuteDetailAndTwoMinuteListing() {
        runner.run(context -> {
            assertThat(context).hasNotFailed();
            CatalogCacheSettings settings = context.getBean(CatalogCacheSettings.class);
            assertThat(settings.enabled()).isTrue();
            assertThat(settings.detailTtl()).isEqualTo(Duration.ofMinutes(15));
        });
        assertEquals(Duration.ofMinutes(2), CatalogCacheSettings.LIST_TTL);
    }

    @Test
    void cacheCanBeDisabledAndDetailTtlOverridden() {
        runner.withPropertyValues("catalog.cache.enabled=false", "catalog.cache.detail-ttl=45m").run(context -> {
            CatalogCacheSettings settings = context.getBean(CatalogCacheSettings.class);
            assertThat(settings.enabled()).isFalse();
            assertThat(settings.detailTtl()).isEqualTo(Duration.ofMinutes(45));
        });
    }

    @ParameterizedTest
    @ValueSource(strings = {"15m", "30m", "60m"})
    void acceptsDetailTtlWithinOpenSpecRange(String ttl) {
        assertEquals(Duration.parse("PT" + ttl.toUpperCase()), new CatalogCacheSettings(true, Duration.parse("PT" + ttl.toUpperCase())).detailTtl());
    }

    @ParameterizedTest
    @ValueSource(strings = {"PT14M59S", "PT60M1S", "PT2M", "PT0S"})
    void rejectsDetailTtlOutsideOpenSpecRange(String ttl) {
        assertThrows(IllegalArgumentException.class, () -> new CatalogCacheSettings(true, Duration.parse(ttl)));
    }

    @Test
    void outOfRangeConfigurationPreventsStartup() {
        runner.withPropertyValues("catalog.cache.detail-ttl=61m").run(context -> assertThat(context).hasFailed());
    }
}
