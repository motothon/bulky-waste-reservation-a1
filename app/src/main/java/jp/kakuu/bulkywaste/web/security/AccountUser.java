package jp.kakuu.bulkywaste.web.security;

import java.util.Collection;
import java.util.List;
import jp.kakuu.bulkywaste.application.support.Actor;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;

/** ログインした職員・業者。業者は自社の地区だけを見る（地区は vendor_id から決まる）。 */
public record AccountUser(long id, String loginId, String displayName, String role, String passwordHash,
        boolean passwordChangeRequired) implements UserDetails {

    @Override
    public Collection<? extends GrantedAuthority> getAuthorities() {
        return List.of(new SimpleGrantedAuthority("ROLE_" + role));
    }

    @Override
    public String getPassword() {
        return passwordHash;
    }

    @Override
    public String getUsername() {
        return loginId;
    }

    public AccountUser passwordChanged() {
        return new AccountUser(id, loginId, displayName, role, null, false);
    }

    public Actor actor() {
        return "STAFF".equals(role) ? Actor.staff(id) : Actor.vendor(id);
    }
}
