package cn.iocoder.yudao.module.tk.dal.mysql;

import cn.iocoder.yudao.framework.mybatis.core.mapper.BaseMapperX;
import cn.iocoder.yudao.module.tk.dal.dataobject.TkTiktokBusinessAuthSessionDO;
import org.apache.ibatis.annotations.Mapper;

@Mapper
public interface TkTiktokBusinessAuthSessionMapper extends BaseMapperX<TkTiktokBusinessAuthSessionDO> {

    default TkTiktokBusinessAuthSessionDO selectByState(String state) {
        return selectOne(TkTiktokBusinessAuthSessionDO::getState, state);
    }
}
