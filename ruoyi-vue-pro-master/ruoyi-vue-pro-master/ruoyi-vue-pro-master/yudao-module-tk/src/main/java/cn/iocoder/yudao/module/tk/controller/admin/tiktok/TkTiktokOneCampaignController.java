package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneCampaignCompareReqVO;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneCampaignCompare;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneCampaignService;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import javax.validation.Valid;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@RestController
@RequestMapping("/tk/tiktok-one/campaigns")
@RequiredArgsConstructor
public class TkTiktokOneCampaignController {

    private final TkTiktokOneCampaignService campaignService;

    @PostMapping("/compare")
    @PreAuthorize("@ss.hasPermission('tk:video-publish-center:query')")
    public CommonResult<TkTiktokOneCampaignCompare.Result> compare(
            @Valid @RequestBody(required = false) TkTiktokOneCampaignCompareReqVO request) {
        return success(campaignService.compare(request == null ? new TkTiktokOneCampaignCompareReqVO() : request));
    }
}
