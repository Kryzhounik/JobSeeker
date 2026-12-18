package com.seeker.easyreasoning;

import com.seeker.tools.api.ProgressSnapshot;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SemanticDuplicateHistoryTest {
    private static VacancySnapshot vacancy(long id, String title, String text, boolean checked, Long duplicateOf) {
        return new VacancySnapshot(id, "linkedin", "job-" + id, 1L, title, text, checked, duplicateOf);
    }

    @Test
    void historySeedsCurrentComparisonsButIsNeverComparedAgainstItselfOrWritten() {
        var history = List.of(vacancy(1, " Java  Engineer ", "historic", false, null),
                vacancy(10, "Other title", "different title", false, null),
                new VacancySnapshot(11, "linkedin", "other-company", 2L,
                        "java engineer", "different company", false, null));
        var current = List.of(
                vacancy(2, "java engineer", "current one", false, null),
                vacancy(3, "JAVA\tENGINEER", "current two", false, null));
        List<String> comparisons = new ArrayList<>();
        List<String> writes = new ArrayList<>();

        SemanticDuplicateBatch.process(current, history, (first, second) -> {
            comparisons.add(first + " -> " + second);
            return false;
        }, (duplicate, original) -> writes.add(duplicate + ":" + original), "run", ignored -> { });

        assertEquals(List.of("historic -> current one", "historic -> current two", "current one -> current two"), comparisons);
        assertEquals(List.of("2:null", "3:null"), writes);
        assertEquals("historic", history.get(0).text());
    }

    @Test
    void checkedCurrentVacancySkipsComparisonsAndHistoricalPairsCountInProgress() {
        var history = List.of(vacancy(1, "Engineer", "historic one", false, null),
                vacancy(2, "Engineer", "historic two", true, null));
        var current = List.of(
                vacancy(3, "Engineer", "checked", true, null),
                vacancy(4, "Engineer", "unchecked", false, null));
        List<String> comparisons = new ArrayList<>();
        List<String> writes = new ArrayList<>();
        List<ProgressSnapshot> progress = new ArrayList<>();

        SemanticDuplicateBatch.process(current, history, (first, second) -> {
            comparisons.add(first + " -> " + second);
            return false;
        }, (duplicate, original) -> writes.add(duplicate + ":" + original), "run", progress::add);

        assertEquals(List.of("historic one -> unchecked", "historic two -> unchecked", "checked -> unchecked"), comparisons);
        assertEquals(List.of("4:null"), writes);
        assertEquals("0 / 3", progress.getFirst().fields().get("Comparisons"));
        assertEquals("3 / 3", progress.getLast().fields().get("Comparisons"));
    }

    @Test
    void confirmedHistoricalMatchLinksOnlyCurrentVacancyAndResumeDoesNotRecompare() {
        var history = List.of(vacancy(1, "Engineer", "canonical", false, null));
        List<String> comparisons = new ArrayList<>();
        List<String> writes = new ArrayList<>();

        SemanticDuplicateBatch.process(List.of(vacancy(3, "Engineer", "incoming", false, null)), history,
                (first, second) -> { comparisons.add(first + " -> " + second); return true; },
                (duplicate, original) -> writes.add(duplicate + ":" + original), "run", ignored -> { });

        assertEquals(List.of("canonical -> incoming"), comparisons);
        assertEquals(List.of("3:1"), writes);

        SemanticDuplicateBatch.process(List.of(vacancy(3, "Engineer", "incoming", true, 1L)), history,
                (first, second) -> { fail("A checked duplicate must not be compared again"); return false; },
                (duplicate, original) -> fail("A checked duplicate must not be written again"),
                "run", ignored -> { });
    }
}
