package cn.iocoder.yudao.module.tk.controller.admin.social;

import cn.iocoder.yudao.framework.apilog.core.annotation.ApiAccessLog;
import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.tk.service.channel.TkChannelAccountService;
import cn.iocoder.yudao.module.tk.service.channel.TkYouTubeSubscriberService;
import com.fasterxml.jackson.databind.JsonNode;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import javax.servlet.http.HttpServletResponse;
import java.util.Map;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequiredArgsConstructor
@RequestMapping("/tk/channel-publish/youtube")
public class TkYouTubeSubscriberController {
    private static final String READ = "@ss.hasPermission('tk:youtube-publish:query')";
    private final TkYouTubeSubscriberService subscribers;
    private final TkChannelAccountService accounts;

    @ModelAttribute
    public void noCache(HttpServletResponse response) { response.setHeader("Cache-Control", "no-store"); }

    @PostMapping("/accounts/{id}/subscribers/authorize") @ApiAccessLog(enable = false)
    @PreAuthorize(READ + " and @ss.hasPermission('tk:youtube-publish:authorize')")
    public CommonResult<Map<String, String>> authorize(@PathVariable("id") long id) {
        return success(accounts.authorizeAnalytics(id));
    }

    @PostMapping("/accounts/{id}/subscribers") @ApiAccessLog(enable = false) @PreAuthorize(READ)
    public CommonResult<JsonNode> channel(@PathVariable("id") long id, @RequestParam(value = "refresh", defaultValue = "false") boolean refresh) {
        return success(subscribers.channel(id, refresh));
    }

    @PostMapping("/history/{id}/subscribers") @ApiAccessLog(enable = false) @PreAuthorize(READ)
    public CommonResult<JsonNode> video(@PathVariable("id") long id, @RequestParam(value = "refresh", defaultValue = "false") boolean refresh) {
        return success(subscribers.video(id, refresh));
    }
}
