package cn.iocoder.yudao.module.tk.service.tiktokbusiness;

import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.module.tk.controller.admin.tiktok.vo.TkTiktokBusinessAccountPageReqVO;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAccountDO;

public interface TkTiktokBusinessAccountService {

    PageResult<TkTiktokBusinessAccountDO> getAccountPage(TkTiktokBusinessAccountPageReqVO reqVO);

    void unbindAccount(Long id);

    TkTiktokBusinessAccountDO getAccount(Long id);

    TkTiktokBusinessAccountDO getAuthorizedAccount(Long id);
}
