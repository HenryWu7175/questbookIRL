package irlquestbook.shared;

import java.util.*;

/** Effective page permissions. API callers cannot supply their own authorization. */
public record PageAccess(Scope scope, Role role, Visibility visibility) {
    public enum Scope {
        LOCAL,
        OWNED,
        SHARED
    }

    public enum Visibility {
        RESTRICTED,
        ANYONE_WITH_LINK;

        /** Applies only after resolving a valid link. Membership is evaluated separately. */
        public Optional<Role> linkAccess(Role granted, boolean authenticated) {
            Objects.requireNonNull(granted);
            if (granted == Role.OWNER)
                throw new IllegalArgumentException("Links cannot grant ownership");
            if (this == RESTRICTED) return Optional.empty();
            return Optional.of(authenticated ? granted : Role.VIEWER);
        }
    }

    public enum Role {
        OWNER,
        EDITOR,
        COMMENTER,
        VIEWER;

        public boolean canEdit() {
            return this == OWNER || this == EDITOR;
        }

        public boolean canComment() {
            return this != VIEWER;
        }
    }

    public PageAccess {
        Objects.requireNonNull(scope);
        Objects.requireNonNull(role);
        Objects.requireNonNull(visibility);
        boolean owner = scope == Scope.OWNED || scope == Scope.LOCAL;
        if (owner != (role == Role.OWNER))
            throw new IllegalArgumentException("Inconsistent ownership");
        if (scope == Scope.LOCAL && visibility != Visibility.RESTRICTED)
            throw new IllegalArgumentException("Local pages are private");
    }

    public boolean canManage() {
        return scope == Scope.OWNED && role == Role.OWNER;
    }
}
