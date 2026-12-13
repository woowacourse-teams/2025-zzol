package coffeeshout.global.redis.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 한 스트림에서 최근에 받은 eventId를 정해진 개수만큼 기억한다.
 * 개수를 넘기면 가장 먼저 받은 eventId부터 잊는다.
 */
class RecentEventIds {

    private final Set<String> eventIds;

    RecentEventIds(int capacity) {
        this.eventIds = Collections.newSetFromMap(new LinkedHashMap<>() {
            @Override
            protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
                return size() > capacity;
            }
        });
    }

    /**
     * @return 처음 받은 eventId면 true, 기억하고 있는 eventId면 false
     */
    synchronized boolean add(String eventId) {
        return eventIds.add(eventId);
    }
}
