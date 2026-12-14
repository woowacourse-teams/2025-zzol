package coffeeshout.global.redis.config;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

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

    synchronized boolean add(String eventId) {
        return eventIds.add(eventId);
    }
}
