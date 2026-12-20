package irlquestbook.service;

import irlquestbook.shared.PageAccess;
import irlquestbook.shared.PageAccess.Role;
import irlquestbook.shared.PageAccess.Scope;
import irlquestbook.shared.PageAccess.Visibility;

import java.util.UUID;

/** Resolves page permissions for the current desktop session. */
public interface SharingService {
    PageAccess access(UUID pageId);

    SharingService LOCAL = id -> new PageAccess(Scope.LOCAL, Role.OWNER, Visibility.RESTRICTED);
}
