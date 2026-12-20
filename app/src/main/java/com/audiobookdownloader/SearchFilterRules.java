package com.audiobookdownloader;

final class SearchFilterRules {
    private SearchFilterRules() {}

    static boolean matchesNarrator(String title, String narrator, String query) {
        String wanted = SearchBookIndex.normal(query);
        String actual = SearchEditionIdentity.voiceKey(title, narrator);
        return wanted.isEmpty() || actual.contains(wanted) || SearchEditionIdentity.sameVoice(actual, wanted);
    }
}
