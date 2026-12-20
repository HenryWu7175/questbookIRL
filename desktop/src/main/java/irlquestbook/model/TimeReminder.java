package irlquestbook.model;

import java.time.LocalDateTime;

/**
 * Proposed reminder settings in local time. Scheduling is outside the current application
 * lifecycle.
 */
public class TimeReminder {
    private LocalDateTime time;
    private String message;
    private Frequency frequency;

    public TimeReminder(LocalDateTime time, String message, Frequency frequency) {
        this.time = time;
        this.message = message;
        this.frequency = frequency;
    }

    public LocalDateTime getTime() {
        return time;
    }

    public String getMessage() {
        return message;
    }

    public Frequency getFrequency() {
        return frequency;
    }

    public void setTime(LocalDateTime time) {
        this.time = time;
    }

    public void setMessage(String message) {
        this.message = message;
    }

    public void setFrequency(Frequency frequency) {
        this.frequency = frequency;
    }
}
