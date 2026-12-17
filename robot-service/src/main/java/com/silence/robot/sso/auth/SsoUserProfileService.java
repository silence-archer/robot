package com.silence.robot.sso.auth;

import com.silence.robot.mapper.TUserMapper;
import com.silence.robot.model.TUser;
import org.springframework.stereotype.Service;

/**
 * 按用户名加载 TUser 资料，不参与密码校验。
 */
@Service
public class SsoUserProfileService {

    private final TUserMapper userMapper;

    public SsoUserProfileService(TUserMapper userMapper) {
        this.userMapper = userMapper;
    }

    public SsoUserProfile load(String username) {
        if (username == null) {
            return null;
        }
        TUser user = userMapper.selectByUsername(username);
        if (user == null) {
            return null;
        }
        return new SsoUserProfile(user.getId(), user.getUsername(), user.getNickname(), user.getRoleNo());
    }
}
