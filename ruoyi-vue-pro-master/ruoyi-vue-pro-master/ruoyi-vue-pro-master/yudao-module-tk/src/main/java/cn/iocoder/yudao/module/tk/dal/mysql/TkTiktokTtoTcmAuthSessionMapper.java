package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokTtoTcmAuthSessionDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TkTiktokTtoTcmAuthSessionMapper extends BaseMapperX<TkTiktokTtoTcmAuthSessionDO> {

    default TkTiktokTtoTcmAuthSessionDO selectByState(String state) {
        return selectOne(TkTiktokTtoTcmAuthSessionDO::getState, state);
    }
}
