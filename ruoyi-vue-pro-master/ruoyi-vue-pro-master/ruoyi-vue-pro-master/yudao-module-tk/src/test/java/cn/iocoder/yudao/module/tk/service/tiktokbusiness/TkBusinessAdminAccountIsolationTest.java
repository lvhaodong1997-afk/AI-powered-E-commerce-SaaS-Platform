package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.common.exception.ServiceException;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;
import cn.iocoder.yudao.module.tk.dal.mysql.TkTiktokBusinessAccountMapper;
import cn.iocoder.yudao.module.tk.service.scope.TkDataScopeService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class TkBusinessAdminAccountIsolationTest {
    @Mock private TkTiktokBusinessAccountMapper accountMapper;
    @Mock private TkDataScopeService dataScopeService;
    @Mock private TkTiktokBusinessTokenCipher tokenCipher;
    @Mock private TkTiktokBusinessApiClient apiClient;
    @InjectMocks private TkTiktokBusinessAccountServiceImpl service;

    @Test
    void rejectsRelayAccountReadsIncludingPublishing() {
        when(accountMapper.selectById(12L)).thenReturn(account(-6L));

        assertThrows(ServiceException.class, () -> service.getAccount(12L));
        assertThrows(ServiceException.class, () -> service.getAuthorizedAccount(12L));
        verifyNoInteractions(dataScopeService, tokenCipher, apiClient);
    }

    @Test
    void rejectsRelayUnbindBeforeTokenRevocation() {
        when(accountMapper.selectById(12L)).thenReturn(account(-6L));

        assertThrows(ServiceException.class, () -> service.unbindAccount(12L));
        verifyNoInteractions(dataScopeService, tokenCipher, apiClient);
    }

    @Test
    void preservesExistingNativeAccountAccess() {
        TkTiktokBusinessAccountDO nativeAccount = account(166L);
        when(accountMapper.selectById(12L)).thenReturn(nativeAccount);

        assertSame(nativeAccount, service.getAuthorizedAccount(12L));
    }

    private static TkTiktokBusinessAccountDO account(long owner) {
        TkTiktokBusinessAccountDO account = TkTiktokBusinessAccountDO.builder().id(12L).companyId(owner)
                .authStatus("AUTHORIZED").accessTokenCipher("test-cipher").build();
        account.setTenantId(owner);
        return account;
    }
}
