package dev.systemdesign.shortener;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import org.junit.jupiter.api.Test;

class LruCacheTest {

    @Test
    void evictsTheLeastRecentlyUsedWhenFull() {
        var cache = new LruCache<String, String>(3);
        cache.put("a", "1");
        cache.put("b", "2");
        cache.put("c", "3");

        cache.put("d", "4");

        assertThat(cache.get("a")).isNull();
        assertThat(cache.get("b")).isEqualTo("2");
        assertThat(cache.size()).isEqualTo(3);
        assertThat(cache.evictions()).isEqualTo(1);
    }

    // O que faz dele um LRU, e não uma fila: ler um item o salva da próxima remoção.
    @Test
    void aReadMakesTheItemTheMostRecent() {
        var cache = new LruCache<String, String>(3);
        cache.put("a", "1");
        cache.put("b", "2");
        cache.put("c", "3");

        cache.get("a");
        cache.put("d", "4");

        assertThat(cache.get("a")).isEqualTo("1");
        assertThat(cache.get("b")).isNull();
    }

    @Test
    void overwritingAKeyDoesNotGrowTheCacheAndRefreshesIt() {
        var cache = new LruCache<String, String>(2);
        cache.put("a", "1");
        cache.put("b", "2");

        cache.put("a", "1'");
        cache.put("c", "3");

        assertThat(cache.get("a")).isEqualTo("1'");
        assertThat(cache.get("b")).isNull();
        assertThat(cache.size()).isEqualTo(2);
    }

    // A hot key: um código lido sem parar sobrevive a qualquer quantidade de códigos frios.
    @Test
    void aHotKeySurvivesAStreamOfColdKeys() {
        var cache = new LruCache<String, String>(10);
        cache.put("viral", "https://example.com/viral");
        for (int i = 0; i < 10_000; i++) {
            cache.put("cold" + i, "x");
            assertThat(cache.get("viral")).isNotNull();
        }
        assertThat(cache.evictions()).isEqualTo(10_000 - 9);
    }

    @Test
    void staysConsistentUnderConcurrentAccess() {
        var cache = new LruCache<Integer, Integer>(100);
        List<Integer> misses = Concurrently.run(20_000, 16, i -> {
            int key = i % 300;
            Integer value = cache.get(key);
            if (value == null) {
                cache.put(key, key);
                return 1;
            }
            assertThat(value).isEqualTo(key);
            return 0;
        });
        assertThat(cache.size()).isEqualTo(100);
        assertThat(misses).contains(1);
    }

    @Test
    void rejectsAZeroCapacity() {
        // Desligar a camada é decisão de quem usa (LinkResolver com local-size 0), não do LRU.
        assertThatThrownBy(() -> new LruCache<String, String>(0)).isInstanceOf(IllegalArgumentException.class);
    }
}
