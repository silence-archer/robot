package com.silence.robot.sso.captcha;

import com.silence.robot.domain.UserInfo;
import com.silence.robot.service.ImageService;
import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.SsoStore;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * 生成图形验证码：复用 {@link ImageService} 绘制，答案存入 {@link SsoStore} 并按 TTL 过期，响应不返回答案。
 */
@Service
public class SsoCaptchaService {

    private static final int CAPTCHA_WIDTH = 100;

    private static final int CAPTCHA_HEIGHT = 40;

    private static final int CAPTCHA_LENGTH = 4;

    private static final String PNG_DATA_URL_PREFIX = "data:image/png;base64,";

    private final SsoStore ssoStore;

    private final ImageService imageService;

    private final SsoProperties properties;

    public SsoCaptchaService(SsoStore ssoStore, ImageService imageService, SsoProperties properties) {
        this.ssoStore = ssoStore;
        this.imageService = imageService;
        this.properties = properties;
    }

    public SsoCaptcha create() {
        UserInfo image = imageService.createImageWithVerifyCode(CAPTCHA_WIDTH, CAPTCHA_HEIGHT, CAPTCHA_LENGTH);
        String captchaId = UUID.randomUUID().toString();
        ssoStore.saveCaptcha(captchaId, image.getImageCode(), properties.getCaptchaTtl());
        return new SsoCaptcha(captchaId, PNG_DATA_URL_PREFIX + image.getImageWithVerifyCode());
    }
}
