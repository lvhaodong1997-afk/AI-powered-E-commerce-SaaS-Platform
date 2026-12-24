package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.tenant.core.aop.TenantIgnore;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokDualAuthTestService;
import cn.iocoder.yudao.module.tk.service.tiktok.TkTiktokDualAuthTestService.Status;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseCookie;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import javax.annotation.Resource;
import javax.annotation.security.PermitAll;
import javax.servlet.http.HttpServletResponse;
import java.util.UUID;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/tk/tiktok-auth/dual-test")
public class TkTiktokDualTestController {
    static final String BROWSER = "__Host-tk-pair";
    private static final String PERMISSION = "@ss.hasPermission('tk:tiktok-account:authorize')";
    @Resource
    private TkTiktokDualAuthTestService service;

    @GetMapping("/available")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Boolean> available() {
        return success(service.available());
    }

    @PostMapping("/start")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Status> start(HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return success(service.start());
    }

    @GetMapping("/{id}/status")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Status> status(@PathVariable("id") String id, HttpServletResponse response) {
        response.setHeader("Cache-Control", "no-store");
        return success(service.status(id));
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Boolean> close(@PathVariable("id") String id) {
        service.close(id);
        return success(true);
    }

    @PostMapping(value = "/{id}/draft", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(PERMISSION + " and @ss.hasPermission('tk:tiktok-publish:create')")
    @ApiAccessLog(enable = false)
    public CommonResult<Status> draft(@PathVariable("id") String id, @RequestParam("file") MultipartFile file,
                                      @RequestParam("confirmed") boolean confirmed) {
        return success(service.draft(id, file, confirmed));
    }

    @PostMapping("/{id}/verify")
    @PreAuthorize(PERMISSION)
    @ApiAccessLog(enable = false)
    public CommonResult<Status> verify(@PathVariable("id") String id) {
        return success(service.verify(id));
    }

    @GetMapping(value = "/phone", produces = MediaType.TEXT_HTML_VALUE)
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(enable = false)
    public String phone(HttpServletResponse response) {
        // The ticket travels in a fragment, never in request URLs or referrer headers.
        return page(response, "双授权测试", "先向应用 B 授予发布和上传权限，再向另一开发者的应用 A 授予公开视频读取权限。"
                + "请两次选择同一个 TikTok 账号。测试员可向 B 账号收件箱发送一条草稿，不会自动公开发布。",
                "<form method='post' action='phone'><input type='hidden' name='ticket'><button disabled>继续前往 TikTok</button></form>"
                + "<script>const key=location.hash.slice(1);history.replaceState(null,'',location.pathname);"
                + "if(/^[a-f0-9]{32}$/.test(key)){document.querySelector('input').value=key;document.querySelector('button').disabled=false;}"
                + "else{document.querySelector('button').textContent='请重新扫码';}</script>");
    }

    @PostMapping(value = "/phone", consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE, produces = MediaType.TEXT_HTML_VALUE)
    @PermitAll
    @TenantIgnore
    @ApiAccessLog(enable = false)
    public String begin(@RequestParam("ticket") String ticket, HttpServletResponse response) {
        String browser = UUID.randomUUID().toString();
        String redirect = service.begin(ticket, browser);
        if (redirect == null) return invalid(response);
        cookie(response, browser, 1800);
        return redirect(response, redirect);
    }

    static String result(HttpServletResponse response, TkTiktokDualAuthTestService.Step step) {
        if (step.getOutcome() == TkTiktokDualAuthTestService.Outcome.NEXT) return redirect(response, step.getRedirect());
        if (step.getOutcome() == TkTiktokDualAuthTestService.Outcome.INVALID) return invalid(response);
        cookie(response, "", 0);
        switch (step.getOutcome()) {
            case COMPLETE:
                return page(response, "两次授权已完成", "请返回电脑核对两个账号。作品和播放量尚未核验。", "");
            case DECLINED:
                return page(response, "测试已取消", "本次测试凭证已清除，未新增正式账号。", "");
            default:
                return page(response, "授权未完成", "请返回电脑查看测试结果。", "");
        }
    }

    private static String invalid(HttpServletResponse response) {
        return page(response, "测试链接已失效", "请重新生成二维码，并在同一个手机浏览器中完成两次授权。", "");
    }

    private static void cookie(HttpServletResponse response, String value, int age) {
        response.addHeader("Set-Cookie", ResponseCookie.from(BROWSER, value).path("/").httpOnly(true)
                .secure(true).sameSite("Lax").maxAge(age).build().toString());
    }

    private static String redirect(HttpServletResponse response, String url) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setStatus(303);
        response.setHeader("Location", url);
        return "";
    }

    private static String page(HttpServletResponse response, String title, String text, String content) {
        response.setHeader("Cache-Control", "no-store");
        response.setHeader("Referrer-Policy", "no-referrer");
        response.setHeader("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; script-src 'unsafe-inline'; frame-ancestors 'none'; base-uri 'none'");
        return "<!doctype html><html lang='zh-CN'><meta charset='utf-8'><meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<title>ClipForge Studio</title><style>body{margin:0 auto;max-width:420px;padding:12vh 24px;font:16px/1.75 system-ui;color:#273449}"
                + "strong{color:#0f766e;font-size:14px}h1{font-size:24px;line-height:1.4}button{width:100%;padding:13px;background:#106b60;color:white;"
                + "font:600 16px system-ui;border:0;border-radius:6px;margin-top:12px}button:disabled{background:#64748b}</style>"
                + "<main><strong>ClipForge Studio</strong><h1>" + title + "</h1><p>" + text + "</p>" + content + "</main></html>";
    }
}
