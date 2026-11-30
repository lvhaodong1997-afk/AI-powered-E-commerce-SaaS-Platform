package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountPageReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountRespVO;
import cn.iocoder.yudao.module.tk.service.tiktoktcm.TkTiktokTtoTcmAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import javax.annotation.Resource;
import javax.validation.Valid;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - TK TikTok 品牌 TCM 账号")
@RestController
@RequestMapping("/tk/tiktok-tto-tcm-account")
@Validated
public class TkTiktokTtoTcmAccountController {

    @Resource
    private TkTiktokTtoTcmAccountService accountService;

    @GetMapping("/page")
    @Operation(summary = "品牌 TCM 账号分页")
    @PreAuthorize("@ss.hasPermission('tk:video-publish-center:query')")
    public CommonResult<PageResult<TkTiktokTtoTcmAccountRespVO>> getPage(@Valid TkTiktokTtoTcmAccountPageReqVO reqVO) {
        return success(accountService.getPage(reqVO));
    }

    @DeleteMapping("/unbind")
    @Operation(summary = "解绑品牌 TCM 账号")
    @PreAuthorize("@ss.hasPermission('tk:tiktok-account:update')")
    public CommonResult<Boolean> unbind(@RequestParam("id") Long id) {
        accountService.unbind(id);
        return success(true);
    }
}
