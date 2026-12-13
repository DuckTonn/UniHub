package com.example.mobile;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.isDisplayed;
import static androidx.test.espresso.matcher.ViewMatchers.withText;

import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

@RunWith(AndroidJUnit4.class)
public class PendingCheckinCountTest {
    @Test
    public void workshopListShowsEmptyQueueOnFreshInstall() {
        try (var scenario = ActivityScenario.launch(WorkshopListActivity.class)) {
            onView(withText("No check-ins waiting to sync")).check(matches(isDisplayed()));
        }
    }
}
