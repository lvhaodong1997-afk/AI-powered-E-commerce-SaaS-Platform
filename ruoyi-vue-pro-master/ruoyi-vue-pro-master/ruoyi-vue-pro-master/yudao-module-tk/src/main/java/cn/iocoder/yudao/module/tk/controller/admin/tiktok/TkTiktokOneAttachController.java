package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneAttachPublishReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOneAttachPublishRespVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokOnePosthocLinkReqVO;
import cn.iocoder.yudao.module.tk.service.tiktokone.TkTiktokOneAttachService;
import com.fasterxml.jackson.databind.JsonNode;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.validation.Valid;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - TK TikTok One 发布并挂载")
@RestController
@RequestMapping("/tk/tiktok-one/attach")
@Validated
public class TkTiktokOneAttachController {

    @Resource
    private TkTiktokOneAttachService attachService;

    @PostMapping("/publish")
    @Operation(summary = "发布并挂载（Business Organic，非普通发布）")
    @PreAuthorize("@ss.hasPermission('tk:tiktok-publish:create')")
    public CommonResult<TkTiktokOneAttachPublishRespVO> publishAndAttach(
            @Valid @RequestBody TkTiktokOneAttachPublishReqVO request) {
        return success(attachService.publishAndAttach(request));
    }

    @GetMapping("/{id}")
    @Operation(summary = "查询并轮询发布并挂载状态")
    @PreAuthorize("@ss.hasPermission('tk:video-publish-center:query')")
    public CommonResult<TkTiktokOneAttachPublishRespVO> get(@PathVariable("id") Long id) {
        return success(attachService.poll(id));
    }

    @GetMapping("/page")
    @Operation(summary = "发布并挂载任务分页")
    @PreAuthorize("@ss.hasPermission('tk:video-publish-center:query')")
    public CommonResult<PageResult<TkTiktokOneAttachPublishRespVO>> page(@Valid PageParam param,
                                                                         @RequestParam(value = "onePublishId", required = false) Long onePublishId) {
        return success(attachService.page(param, onePublishId));
    }

    @PostMapping("/link/brand")
    @Operation(summary = "备选：品牌事后挂载 /tto/tcm/campaign/link/")
    @PreAuthorize("@ss.hasPermission('tk:tiktok-publish:create')")
    public CommonResult<JsonNode> brandLink(@Valid @RequestBody TkTiktokOnePosthocLinkReqVO request) {
        return success(attachService.brandLink(request));
    }

    @GetMapping("/link/brand/status")
    @Operation(summary = "备选：品牌事后挂载状态 /tto/tcm/campaign/link/status/")
    @PreAuthorize("@ss.hasPermission('tk:video-publish-center:query')")
    public CommonResult<JsonNode> brandLinkStatus(@Valid TkTiktokOnePosthocLinkReqVO request) {
        return success(attachService.brandLinkStatus(request));
    }

    @PostMapping("/link/creator")
    @Operation(summary = "备选：达人事后挂载 /tto/creator/campaign/video/link/")
    @PreAuthorize("@ss.hasPermission('tk:tiktok-publish:create')")
    public CommonResult<JsonNode> creatorLink(@Valid @RequestBody TkTiktokOnePosthocLinkReqVO request) {
        return success(attachService.creatorLink(request));
    }

    @GetMapping("/link/creator/requests")
    @Operation(summary = "备选：达人查看挂载请求 /tto/creator/link/request/get/")
    @PreAuthorize("@ss.hasPermission('tk:video-publish-center:query')")
    public CommonResult<JsonNode> creatorLinkRequests(@Valid TkTiktokOnePosthocLinkReqVO request) {
        return success(attachService.creatorLinkRequests(request));
    }

    @PostMapping("/link/creator/confirm")
    @Operation(summary = "备选：达人确认挂载请求 /tto/creator/link/request/confirm/")
    @PreAuthorize("@ss.hasPermission('tk:tiktok-publish:create')")
    public CommonResult<JsonNode> creatorConfirm(@Valid @RequestBody TkTiktokOnePosthocLinkReqVO request) {
        return success(attachService.creatorConfirmLink(request));
    }
}
