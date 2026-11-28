package cn.iocoder.yudao.module.tk.controller.admin.tiktok;

import cn.iocoder.yudao.framework.common.pojo.CommonResult;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.common.util.object.BeanUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAccountPageReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAccountRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessAccountService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import javax.annotation.Resource;
import javax.validation.Valid;
import java.time.LocalDateTime;

import static cn.iocoder.yudao.framework.common.pojo.CommonResult.success;

@Tag(name = "管理后台 - TK TikTok 商务发布账号")
@RestController
@RequestMapping("/tk/tiktok-business-account")
@Validated
public class TkTiktokBusinessAccountController {

    @Resource
    private TkTiktokBusinessAccountService accountService;

    @GetMapping("/page")
    @Operation(summary = "获得商务发布账号分页")
    @PreAuthorize("@ss.hasPermission('tk:video-publish-center:query')")
    public CommonResult<PageResult<TkTiktokBusinessAccountRespVO>> getAccountPage(
            @Valid TkTiktokBusinessAccountPageReqVO reqVO) {
        PageResult<TkTiktokBusinessAccountDO> pageResult = accountService.getAccountPage(reqVO);
        PageResult<TkTiktokBusinessAccountRespVO> resp = BeanUtils.toBean(pageResult, TkTiktokBusinessAccountRespVO.class);
        LocalDateTime now = LocalDateTime.now();
        resp.getList().forEach(account -> deriveTokenStatus(account, now));
        return success(resp);
    }

    @DeleteMapping("/unbind")
    @Operation(summary = "解绑商务发布授权")
    @PreAuthorize("@ss.hasPermission('tk:tiktok-account:update')")
    public CommonResult<Boolean> unbindAccount(@RequestParam("id") Long id) {
        accountService.unbindAccount(id);
        return success(true);
    }

    static void deriveTokenStatus(TkTiktokBusinessAccountRespVO account, LocalDateTime now) {
        if (account == null) {
            return;
        }
        if (!"AUTHORIZED".equals(account.getAuthStatus())
                || account.getRefreshTokenExpireTime() == null
                || !account.getRefreshTokenExpireTime().isAfter(now)) {
            account.setTokenStatus("EXPIRED");
            return;
        }
        if (account.getAccessTokenExpireTime() == null
                || !account.getAccessTokenExpireTime().isAfter(now.plusMinutes(30))
                || !"VALID".equals(account.getTokenStatus())) {
            account.setTokenStatus("AUTO_REFRESH");
            return;
        }
        account.setTokenStatus("VALID");
    }
}
