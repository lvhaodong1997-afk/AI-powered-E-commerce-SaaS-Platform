package cn.iocoder.yudao.module.tk.controller.admin.voice;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.tk.controller.admin.voice.vo.TkMiniMaxVoiceOptionRespVO;
import cn.iocoder.yudao.module.tk.service.voice.TkQwenVoices;
import cn.iocoder.yudao.module.tk.service.voice.TkVoiceFavoriteService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequiredArgsConstructor
public class TkQwenVoiceController {
    private final TkVoiceFavoriteService favorites;

    @GetMapping("/tk/voice/qwen/options")
    @PreAuthorize("@ss.hasPermission('tk:generation:query')")
    public CommonResult<List<TkMiniMaxVoiceOptionRespVO>> options(
            @RequestParam(value = "language", defaultValue = "zh-cn") String language) {
        return CommonResult.success(TkQwenVoices.options(language, favorites.getFavorites("QWEN")));
    }
}
