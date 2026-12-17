package com.javatoapk.ide.build;

/** Derleme hattından arayüze ilerleme bildirimi. Çağrılar derleme iş parçacığından gelir. */
public interface BuildListener {
    /** @param percent 0-100 */
    void onStage(String stage, int percent);

    void onLog(String line);

    void onIssue(Issue issue);
}
