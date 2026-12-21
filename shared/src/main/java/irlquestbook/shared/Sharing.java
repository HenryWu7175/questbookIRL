package irlquestbook.shared;

import irlquestbook.shared.PageAccess.Role;

import java.util.*;

/** Sharing requests and responses. Only the creation response includes a link secret. */
public final class Sharing {
    private Sharing() {}

    public record Invite(String email, Role role) {}

    public record Invitation(UUID id, String page, String sender, Role role, String expires) {}

    public record Pending(UUID id, String email, Role role, String expires) {}

    public record LinkRequest(Role role, Integer days) {}

    public record Link(Role role, String expires) {}

    public record Secret(String token) {}

    public record Access(
            long revision, List<CloudPage.Member> members, List<Pending> pending, Link link) {}
}
