package com.silence.robot.sso.captcha;

/**
 * 验证码响应数据：只包含随机标识与 PNG 图片 Data URL，不包含验证码答案。
 */
public record SsoCaptcha(String captchaId, String imageDataUrl) {
}
