package com.silence.robot.sso.captcha;

import com.silence.robot.domain.UserInfo;
import com.silence.robot.service.ImageService;
import com.silence.robot.sso.config.SsoProperties;
import com.silence.robot.sso.store.SsoStore;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class SsoCaptchaServiceTest {

    @Test
    void createReturnsDataUrlAndStoresAnswerWithoutLeakingIt() {
        SsoStore store = mock(SsoStore.class);
        ImageService imageService = mock(ImageService.class);
        UserInfo image = new UserInfo();
        image.setImageCode("ABCD");
        image.setImageWithVerifyCode("PNG");
        when(imageService.createImageWithVerifyCode(100, 40, 4)).thenReturn(image);
        SsoProperties properties = new SsoProperties();

        SsoCaptchaService service = new SsoCaptchaService(store, imageService, properties);
        SsoCaptcha captcha = service.create();

        assertNotNull(captcha.captchaId());
        assertNotNull(UUID.fromString(captcha.captchaId()));
        assertEquals("data:image/png;base64,PNG", captcha.imageDataUrl());
        assertFalse(captcha.imageDataUrl().contains("ABCD"));
        assertNotEquals(captcha.captchaId(), captcha.imageDataUrl());
        verify(imageService).createImageWithVerifyCode(100, 40, 4);
        verify(store).saveCaptcha(captcha.captchaId(), "ABCD", Duration.ofSeconds(60));
    }

    @Test
    void createUsesConfiguredCaptchaTtlAndUniqueIds() {
        SsoStore store = mock(SsoStore.class);
        ImageService imageService = mock(ImageService.class);
        UserInfo image = new UserInfo();
        image.setImageCode("ABCD");
        image.setImageWithVerifyCode("PNG");
        when(imageService.createImageWithVerifyCode(100, 40, 4)).thenReturn(image);
        SsoProperties properties = new SsoProperties();
        properties.setCaptchaTtl(Duration.ofSeconds(45));

        SsoCaptchaService service = new SsoCaptchaService(store, imageService, properties);
        SsoCaptcha first = service.create();
        SsoCaptcha second = service.create();

        assertNotEquals(first.captchaId(), second.captchaId());
        verify(store).saveCaptcha(first.captchaId(), "ABCD", Duration.ofSeconds(45));
        verify(store).saveCaptcha(second.captchaId(), "ABCD", Duration.ofSeconds(45));
    }
}
