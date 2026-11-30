package com.seeker.guifx;

import java.util.Map;

record JobSortGeography(Map<String, Integer> locations, Map<String, Integer> relocation) {
    JobSortGeography {
        locations = Map.copyOf(locations);
        relocation = Map.copyOf(relocation);
    }
}
