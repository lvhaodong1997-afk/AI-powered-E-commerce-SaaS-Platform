package cn.iocoder.yudao.module.tk.service.tiktoktcm;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.tenant.core.util.TenantUtils;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountPageReqVO;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokTtoTcmAccountRespVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokTtoTcmAccountMapper;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import cn.iocoder.yudao.module.tk.service.scope.TkUserScope;
import cn.iocoder.yudao.module.tk.service.tiktokbusiness.TkTiktokBusinessApiClient;
import org.springframework.stereotype.Service;
import org.springframework.validation.annotation.Validated;

import javax.annotation.Resource;
import java.util.stream.Collectors;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_TTO_TCM_ACCOUNT_NOT_EXISTS;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_USER_SCOPE_NOT_CONFIGURED;

@Service
@Validated
public class TkTiktokTtoTcmAccountServiceImpl implements TkTiktokTtoTcmAccountService {

    @Resource
    private TkTiktokTtoTcmAccountMapper accountMapper;
    @Resource
    private TkTiktokTtoTcmTokenCipher tokenCipher;
    @Resource
    private TkTiktokBusinessApiClient apiClient;
    @Resource
    private TkDataScopeService dataScopeService;

    @Override
    public PageResult<TkTiktokTtoTcmAccountRespVO> getPage(TkTiktokTtoTcmAccountPageReqVO reqVO) {
        TkUserScope scope = requireScope();
        Long companyId = dataScopeService.getWritableCompanyId(reqVO.getCompanyId());
        if (companyId == null && !scope.canReadAllTenantRecords()) {
            companyId = scope.getTenantId();
        }
        Long queryCompanyId = companyId;
        PageResult<TkTiktokTtoTcmAccountDO> page = TenantUtils.execute(scope.getTenantId(),
                () -> accountMapper.selectPage(reqVO, queryCompanyId));
        return new PageResult<>(page.getList().stream().map(this::toResp).collect(Collectors.toList()), page.getTotal());
    }

    @Override
    public void unbind(Long id) {
        TkUserScope scope = requireScope();
        TenantUtils.execute(scope.getTenantId(), () -> {
            TkTiktokTtoTcmAccountDO account = accountMapper.selectById(id);
            if (!isSiteAccount(account)) {
                throw exception(TK_TIKTOK_TTO_TCM_ACCOUNT_NOT_EXISTS);
            }
            dataScopeService.validateWritable(account.getTenantId(), account.getCompanyId());
            if (StrUtil.isNotBlank(account.getAccessTokenCipher())) {
                try {
                    apiClient.revokeTcmAccessToken(tokenCipher.decrypt(account.getAccessTokenCipher()));
                } catch (Exception ignored) {
                    // best-effort revoke
                }
            }
            account.setAccessTokenCipher(null);
            account.setTokenStatus("INVALID");
            account.setAuthStatus("UNAUTHORIZED");
            account.setFailReason(null);
            accountMapper.updateById(account);
        });
    }

    @Override
    public TkTiktokTtoTcmAccountDO getAuthorizedAccount(Long companyId) {
        TkUserScope scope = requireScope();
        return TenantUtils.execute(scope.getTenantId(), () -> accountMapper.selectFirstAuthorized(companyId));
    }

    @Override
    public String getValidAccessToken(Long accountId) {
        TkUserScope scope = requireScope();
        return TenantUtils.execute(scope.getTenantId(), () -> {
            TkTiktokTtoTcmAccountDO account = accountMapper.selectById(accountId);
            if (!isSiteAccount(account) || !"AUTHORIZED".equals(account.getAuthStatus())
                    || !"VALID".equals(account.getTokenStatus())
                    || StrUtil.isBlank(account.getAccessTokenCipher())) {
                throw exception(TK_TIKTOK_TTO_TCM_ACCOUNT_NOT_EXISTS);
            }
            return tokenCipher.decrypt(account.getAccessTokenCipher());
        });
    }


    @Override
    public TkTiktokTtoTcmAccountDO getAccount(Long id) {
        TkUserScope scope = requireScope();
        return TenantUtils.execute(scope.getTenantId(), () -> {
            TkTiktokTtoTcmAccountDO account = accountMapper.selectById(id);
            if (!isSiteAccount(account)) {
                throw exception(TK_TIKTOK_TTO_TCM_ACCOUNT_NOT_EXISTS);
            }
            dataScopeService.validateWritable(account.getTenantId(), account.getCompanyId());
            return account;
        });
    }

    private static boolean isSiteAccount(TkTiktokTtoTcmAccountDO account) {
        return account != null && account.getTenantId() != null && account.getTenantId() > 0;
    }

    private TkTiktokTtoTcmAccountRespVO toResp(TkTiktokTtoTcmAccountDO account) {
        TkTiktokTtoTcmAccountRespVO vo = new TkTiktokTtoTcmAccountRespVO();
        vo.setId(account.getId());
        vo.setCompanyId(account.getCompanyId());
        vo.setTtoTcmAccountId(account.getTtoTcmAccountId());
        vo.setTtoTcmAccountIds(account.getTtoTcmAccountIds());
        vo.setAdvertiserIds(account.getAdvertiserIds());
        vo.setDisplayName(account.getDisplayName());
        vo.setScopes(account.getScopes());
        vo.setTokenStatus(account.getTokenStatus());
        vo.setAuthStatus(account.getAuthStatus());
        vo.setLastAuthTime(account.getLastAuthTime());
        vo.setFailReason(account.getFailReason());
        return vo;
    }

    private TkUserScope requireScope() {
        TkUserScope scope = dataScopeService.getCurrentScope();
        if (scope.getTenantId() == null || scope.getTenantId() <= 0) {
            throw exception(TK_USER_SCOPE_NOT_CONFIGURED);
        }
        return scope;
    }
}
