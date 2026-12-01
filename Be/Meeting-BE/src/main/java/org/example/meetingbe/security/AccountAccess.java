package org.example.meetingbe.security;
import org.example.meetingbe.model.User;
import org.example.meetingbe.repository.IUserRepo;
import org.springframework.stereotype.Component;
import org.springframework.security.core.Authentication;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

@Component
public class AccountAccess {
    private final IUserRepo users;
    public AccountAccess(IUserRepo users) { this.users = users; }
    public User current(Authentication auth) {
        if (auth == null || !auth.isAuthenticated() || "anonymousUser".equals(auth.getPrincipal()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED);
        User u = users.findByUserName(auth.getName());
        if (u == null || Boolean.TRUE.equals(u.getStatus())) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
        return u;
    }
    public void own(Authentication auth, Long id) {
        User u = current(auth);
        boolean admin = u.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getRoleName()));
        if (!u.getId().equals(id) && !admin) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
    public void own(Authentication auth, String name) {
        User u = current(auth);
        boolean admin = u.getRoles().stream().anyMatch(r -> "ADMIN".equals(r.getRoleName()));
        if (!u.getUserName().equals(name) && !admin) throw new ResponseStatusException(HttpStatus.FORBIDDEN);
    }
}
