package irlquestbook.service;

import java.util.*;

/** Provider boundary. Only the application's user ID crosses into the desktop UI. */
public interface AuthService {
    enum Action {
        SIGN_IN,
        REGISTER,
        RECOVER,
        GOOGLE,
        RESTORE,
        SIGN_OUT
    }

    Optional<UUID> currentUser();

    boolean available(Action action);

    /** Launch a provider-managed flow without collecting passwords in JavaFX. */
    void start(Action action);

    default void start(Action action, boolean remember) {
        start(action);
    }

    default boolean busy() {
        return false;
    }

    default String message() {
        return "";
    }

    default void listen(Runnable change) {}

    default void cancel() {}

    default boolean canCancel() {
        return false;
    }

    AuthService OFFLINE =
            new AuthService() {
                public Optional<UUID> currentUser() {
                    return Optional.empty();
                }

                public boolean available(Action action) {
                    return false;
                }

                public void start(Action action) {
                    throw new UnsupportedOperationException("Offline session");
                }
            };
}
