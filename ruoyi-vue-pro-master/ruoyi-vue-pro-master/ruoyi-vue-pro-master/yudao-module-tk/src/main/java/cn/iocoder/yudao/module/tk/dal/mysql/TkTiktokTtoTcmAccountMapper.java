package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.iocoder.yudao.framework.common.pojo.PageParam;
import cn.iocoder.yudao.framework.common.pojo.PageResult;
import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.framework.mybatis.core.query.LambdaQueryWrapperX;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAccountDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TkTiktokTtoTcmAccountMapper extends BaseMapperX<TkTiktokTtoTcmAccountDO> {

    default TkTiktokTtoTcmAccountDO selectByTcmAccountId(String ttoTcmAccountId) {
        return selectOne(TkTiktokTtoTcmAccountDO::getTtoTcmAccountId, ttoTcmAccountId);
    }

    default TkTiktokTtoTcmAccountDO selectFirstAuthorized(Long companyId) {
        return selectOne(new LambdaQueryWrapperX<TkTiktokTtoTcmAccountDO>()
                .eqIfPresent(TkTiktokTtoTcmAccountDO::getCompanyId, companyId)
                .gt(TkTiktokTtoTcmAccountDO::getTenantId, 0L)
                .eq(TkTiktokTtoTcmAccountDO::getAuthStatus, "AUTHORIZED")
                .eq(TkTiktokTtoTcmAccountDO::getTokenStatus, "VALID")
                .orderByDesc(TkTiktokTtoTcmAccountDO::getLastAuthTime)
                .last("LIMIT 1"));
    }

    default PageResult<TkTiktokTtoTcmAccountDO> selectPage(PageParam param, Long companyId) {
        return selectPage(param, new LambdaQueryWrapperX<TkTiktokTtoTcmAccountDO>()
                .eqIfPresent(TkTiktokTtoTcmAccountDO::getCompanyId, companyId)
                .gt(TkTiktokTtoTcmAccountDO::getTenantId, 0L)
                .orderByDesc(TkTiktokTtoTcmAccountDO::getId));
    }
}
