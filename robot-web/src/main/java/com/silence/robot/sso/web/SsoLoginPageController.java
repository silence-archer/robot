package com.silence.robot.sso.web;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.stereotype.Controller;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ResponseBody;
import org.springframework.web.util.HtmlUtils;

/**
 * SSO 登录页：服务端渲染独立 HTML 表单，带当前会话的 CSRF 隐藏字段，不依赖外部前端资源。
 */
@Controller
public class SsoLoginPageController {

    public static final String LOGIN_PATH = "/sso/login";

    public static final String ERROR_MESSAGE = "用户名、密码或验证码错误";

    public static final String SUCCESS_MESSAGE = "登录成功";

    public static final String LOGOUT_MESSAGE = "已退出登录";

    private static final String CSRF_PARAMETER_FALLBACK = "_csrf";

    @GetMapping(value = LOGIN_PATH, produces = "text/html;charset=UTF-8")
    @ResponseBody
    public String loginPage(HttpServletRequest request) {
        StringBuilder html = new StringBuilder(2048);
        html.append("<!DOCTYPE html>\n")
                .append("<html lang=\"zh-CN\">\n<head>\n")
                .append("<meta charset=\"UTF-8\">\n")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                .append("<title>SSO 登录</title>\n")
                .append("<style>")
                .append("body{font-family:system-ui,-apple-system,'Segoe UI',sans-serif;background:#f5f6f8;margin:0;")
                .append("display:flex;min-height:100vh;align-items:center;justify-content:center;}")
                .append("main{width:320px;background:#fff;padding:28px;border-radius:8px;box-shadow:0 2px 12px rgba(0,0,0,.12);}")
                .append("h1{font-size:20px;margin:0 0 18px;}")
                .append("label{display:block;margin:12px 0;font-size:14px;}")
                .append("input[type=text],input[type=password]{display:block;width:100%;box-sizing:border-box;")
                .append("margin-top:6px;padding:8px;border:1px solid #c9ced6;border-radius:4px;font-size:14px;}")
                .append(".captcha{display:flex;align-items:center;gap:10px;margin:8px 0 18px;}")
                .append(".captcha img{width:100px;height:40px;border:1px solid #c9ced6;cursor:pointer;}")
                .append("button{width:100%;padding:10px;border:0;border-radius:4px;background:#2563eb;color:#fff;")
                .append("font-size:15px;cursor:pointer;}")
                .append(".message{padding:8px 10px;margin-bottom:14px;border-radius:4px;font-size:14px;}")
                .append(".message.error{background:#fdecec;color:#b42318;}")
                .append(".message.success{background:#e7f6ec;color:#067647;}")
                .append(".message.logout{background:#eef2f7;color:#344054;}")
                .append("</style>\n</head>\n<body>\n<main>\n")
                .append("<h1>SSO 登录</h1>\n");

        if (request.getParameter("error") != null) {
            html.append("<div class=\"message error\">").append(ERROR_MESSAGE).append("</div>\n");
        }
        if (request.getParameter("success") != null) {
            html.append("<div class=\"message success\">").append(SUCCESS_MESSAGE).append("</div>\n");
        }
        if (request.getParameter("logout") != null) {
            html.append("<div class=\"message logout\">").append(LOGOUT_MESSAGE).append("</div>\n");
        }

        html.append("<form action=\"/sso/login\" method=\"post\">\n")
                .append(renderCsrfHiddenInput(request))
                .append("<label>用户名<input type=\"text\" name=\"username\" autocomplete=\"username\" required></label>\n")
                .append("<label>密码<input type=\"password\" name=\"password\" autocomplete=\"current-password\" required></label>\n")
                .append("<label>验证码<input type=\"text\" name=\"captchaCode\" maxlength=\"8\" autocomplete=\"off\" required></label>\n")
                .append("<input type=\"hidden\" name=\"captchaId\" id=\"captchaId\" value=\"\">\n")
                .append("<div class=\"captcha\">")
                .append("<img id=\"captchaImage\" alt=\"验证码\" width=\"100\" height=\"40\" onclick=\"loadCaptcha()\">")
                .append("<span>点击图片刷新</span></div>\n")
                .append("<button type=\"submit\">登录</button>\n")
                .append("</form>\n")
                .append("</main>\n<script>\n")
                .append("function loadCaptcha(){\n")
                .append("fetch('/sso/captcha',{credentials:'same-origin'})\n")
                .append(".then(function(response){return response.json();})\n")
                .append(".then(function(data){\n")
                .append("document.getElementById('captchaId').value=data.captchaId;\n")
                .append("document.getElementById('captchaImage').src=data.imageDataUrl;\n")
                .append("});\n}\n")
                .append("loadCaptcha();\n")
                .append("</script>\n</body>\n</html>\n");
        return html.toString();
    }

    private static String renderCsrfHiddenInput(HttpServletRequest request) {
        CsrfToken csrfToken = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
        if (csrfToken == null) {
            csrfToken = (CsrfToken) request.getAttribute(CSRF_PARAMETER_FALLBACK);
        }
        if (csrfToken == null) {
            return "";
        }
        String parameterName = StringUtils.hasText(csrfToken.getParameterName())
                ? csrfToken.getParameterName()
                : CSRF_PARAMETER_FALLBACK;
        return "<input type=\"hidden\" name=\"" + HtmlUtils.htmlEscape(parameterName)
                + "\" value=\"" + HtmlUtils.htmlEscape(csrfToken.getToken()) + "\">\n";
    }
}
