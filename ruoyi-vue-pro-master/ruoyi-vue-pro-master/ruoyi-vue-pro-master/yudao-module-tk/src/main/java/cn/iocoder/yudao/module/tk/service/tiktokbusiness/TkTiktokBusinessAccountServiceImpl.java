package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.hutool.core.util.StrUtil;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAccountPageReqVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import javax.annotation.Resource;

import static cn.iocoder.yudao.framework.common.exception.util.ServiceExceptionUtil.exception;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_ACCOUNT_NOT_EXISTS;
import static cn.iocoder.yudao.module.tk.enums.ErrorCodeConstants.TK_TIKTOK_BUSINESS_ACCOUNT_UNAUTHORIZED;

@Service
@Validated
@Slf4j
public class TkTiktokBusinessAccountServiceImpl implements TkTiktokBusinessAccountService {

    @Resource
    private TkTiktokBusinessAccountMapper accountMapper;
    @Resource
    private TkDataScopeService dataScopeService;
    @Resource
    private TkTiktokBusinessTokenCipher tokenCipher;
    @Resource
    private TkTiktokBusinessApiClient apiClient;

    @Override
    public PageResult<TkTiktokBusinessAccountDO> getAccountPage(TkTiktokBusinessAccountPageReqVO reqVO) {
        return accountMapper.selectPage(reqVO, dataScopeService.getCurrentScope());
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public void unbindAccount(Long id) {
        TkTiktokBusinessAccountDO account = requireSiteAccount(id);
        dataScopeService.validateReadable(account.getTenantId(), account.getCompanyId(), null);
        dataScopeService.validateWritable(account.getTenantId(), account.getCompanyId());
        if (StrUtil.isNotBlank(account.getAccessTokenCipher())) {
            try {
                apiClient.revokeAccessToken(tokenCipher.decrypt(account.getAccessTokenCipher()));
            } catch (Exception ex) {
                log.info("[unbindAccount][business revoke skipped, accountId({}) errorType({})]",
                        account.getId(), ex.getClass().getSimpleName());
            }
        }
        account.setAccessTokenCipher(null);
        account.setRefreshTokenCipher(null);
        account.setAccessTokenExpireTime(null);
        account.setRefreshTokenExpireTime(null);
        account.setTokenStatus("INVALID");
        account.setAuthStatus("UNAUTHORIZED");
        account.setStatus(1);
        account.setFailReason("用户已解绑商务发布授权");
        accountMapper.updateById(account);
    }


    @Override
    public TkTiktokBusinessAccountDO getAccount(Long id) {
        TkTiktokBusinessAccountDO account = requireSiteAccount(id);
        dataScopeService.validateReadable(account.getTenantId(), account.getCompanyId(), null);
        return account;
    }

    private TkTiktokBusinessAccountDO requireSiteAccount(Long id) {
        TkTiktokBusinessAccountDO account = accountMapper.selectById(id);
        if (account == null || account.getTenantId() == null || account.getTenantId() <= 0) {
            throw exception(TK_TIKTOK_BUSINESS_ACCOUNT_NOT_EXISTS);
        }
        return account;
    }

    @Override
    public TkTiktokBusinessAccountDO getAuthorizedAccount(Long id) {
        TkTiktokBusinessAccountDO account = getAccount(id);
        if (!"AUTHORIZED".equals(account.getAuthStatus())) {
            throw exception(TK_TIKTOK_BUSINESS_ACCOUNT_UNAUTHORIZED);
        }
        return account;
    }

}
