package com.silence.robot.sso.web;

import com.silence.robot.sso.captcha.SsoCaptcha;
import com.silence.robot.sso.captcha.SsoCaptchaService;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * SSO 图形验证码端点。
 */
@RestController
public class SsoCaptchaController {

    private final SsoCaptchaService captchaService;

    public SsoCaptchaController(SsoCaptchaService captchaService) {
        this.captchaService = captchaService;
    }

    @GetMapping("/sso/captcha")
    public SsoCaptcha captcha(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return captchaService.create();
    }
}
