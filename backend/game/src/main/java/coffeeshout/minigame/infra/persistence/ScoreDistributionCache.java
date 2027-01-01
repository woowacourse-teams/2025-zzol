package coffeeshout.minigame.infra.persistence;

import coffeeshout.minigame.config.MemberRecordCacheProperties;
import coffeeshout.minigame.domain.MiniGameType;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.github.benmanes.caffeine.cache.LoadingCache;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.binder.cache.CaffeineCacheMetrics;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(MemberRecordCacheProperties.class)
class ScoreDistributionCache {

    private static final String KEY = "all";

    private final LoadingCache<String, Map<MiniGameType, ScoreDistribution>> cache;

    ScoreDistributionCache(
            ScoreDistributionQuery query,
            MemberRecordCacheProperties properties,
            ExecutorService virtualThreadExecutor,
            MeterRegistry meterRegistry) {
        this.cache = Caffeine.newBuilder()
                .refreshAfterWrite(properties.refreshAfterWrite())
                .expireAfterWrite(properties.expireAfterWrite())
                .executor(virtualThreadExecutor)
                .recordStats()
                .build(key -> query.findAll());
        CaffeineCacheMetrics.monitor(meterRegistry, cache, "member-score-distribution");
    }

    ScoreDistribution get(MiniGameType type) {
        return cache.get(KEY).getOrDefault(type, ScoreDistribution.empty(type));
    }
}
