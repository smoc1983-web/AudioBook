package com.audiobookdownloader;

import org.junit.Test;
import static org.junit.Assert.*;

public class SearchFilterRulesTest {
    @Test public void narratorUsesSourceFieldsOrAnExplicitTitleLabel() {
        assertTrue(SearchFilterRules.matchesNarrator("Книга", "Пётр Иванов", "петр"));
        assertTrue(SearchFilterRules.matchesNarrator("Книга (читает Пётр Иванов)", "", "иванов"));
        assertFalse(SearchFilterRules.matchesNarrator("Приключения Петра", "", "петр"));
        assertFalse(SearchFilterRules.matchesNarrator("Книга (читает Пётр)", "Иван", "петр"));
    }

    @Test public void allowReversedFullNameButNotAnotherNarratorOrVolume() {
        assertTrue(SearchFilterRules.matchesNarrator("Книга", "Пётр Иванов", "иванов петр"));
        assertTrue(SearchFilterRules.matchesNarrator("Книга [читает Иванов Пётр]", "", "Пётр Иванов"));
        assertFalse(SearchFilterRules.matchesNarrator("Книга", "Пётр Петрович Иванов", "Иванов Пётр"));
        assertFalse(SearchFilterRules.matchesNarrator("Книга", "Иван Петров", "Пётр Иванов"));
        assertNotEquals(SearchBookIndex.titleKey("Часть V. Тени"), SearchBookIndex.titleKey("Часть VI. Тени"));
        assertEquals(SearchBookIndex.keys("Тени", "Пётр Иванов").author,
                     SearchBookIndex.keys("Тени", "Иванов Петр").author);
    }

    @Test public void blankInputLeavesUnknownNarratorsVisible() {
        assertTrue(SearchFilterRules.matchesNarrator("Книга", "", " "));
        assertTrue(SearchFilterRules.matchesNarrator("Книга", "", "…"));
        assertFalse(SearchFilterRules.matchesNarrator("Книга", "", "иван"));
    }
}
