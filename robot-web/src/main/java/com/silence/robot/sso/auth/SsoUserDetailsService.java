package com.silence.robot.sso.auth;

import com.silence.robot.mapper.TUserMapper;
import com.silence.robot.model.TUser;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.List;

/**
 * 从 TUser 表读取登录用户，未知用户统一抛出 "Bad credentials" 以避免暴露账号是否存在。
 */
@Service
public class SsoUserDetailsService implements UserDetailsService {

    private final TUserMapper userMapper;

    public SsoUserDetailsService(TUserMapper userMapper) {
        this.userMapper = userMapper;
    }

    @Override
    public UserDetails loadUserByUsername(String username) throws UsernameNotFoundException {
        TUser user = username == null ? null : userMapper.selectByUsername(username);
        if (user == null) {
            throw new UsernameNotFoundException("Bad credentials");
        }
        List<GrantedAuthority> authorities = StringUtils.hasText(user.getRoleNo())
                ? AuthorityUtils.createAuthorityList("ROLE_" + user.getRoleNo())
                : AuthorityUtils.NO_AUTHORITIES;
        return new User(user.getUsername(), user.getPassword(), authorities);
    }
}
