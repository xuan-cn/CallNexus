package org.dromara.ivr.service;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import lombok.RequiredArgsConstructor;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.common.tenant.helper.TenantHelper;
import org.dromara.ivr.domain.IvrCallerNumberList;
import org.dromara.ivr.mapper.IvrCallerNumberListMapper;
import org.dromara.ivr.support.IvrCallerNumbers;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
@RequiredArgsConstructor
public class IvrCallerNumberListService {
    private final IvrCallerNumberListMapper mapper;

    public record Input(@NotBlank @Size(max = 80) String name,
                        @NotNull @Size(max = 12000) String callerNumbers, @NotNull Boolean enabled) { }

    public record View(Long id, String name, String callerNumbers, Boolean enabled) { }

    public List<View> lists(boolean includeNumbers) {
        var query = tenantList(TenantHelper.getTenantId());
        if (!includeNumbers) {
            query.select(IvrCallerNumberList::getId, IvrCallerNumberList::getName, IvrCallerNumberList::getEnabled);
        }
        return mapper.selectList(query.orderByAsc(IvrCallerNumberList::getName, IvrCallerNumberList::getId))
            .stream().map(item -> new View(item.getId(), item.getName(), item.getCallerNumbers(), item.getEnabled())).toList();
    }

    public Long save(Long id, Input input) {
        String tenant = TenantHelper.getTenantId();
        var item = id == null ? new IvrCallerNumberList() : mapper.selectOne(tenantList(tenant).eq(IvrCallerNumberList::getId, id));
        if (item == null) throw new ServiceException("来电号码库不存在");
        item.setTenantId(tenant);
        item.setName(input.name().strip());
        item.setCallerNumbers(IvrCallerNumbers.normalizeList(input.callerNumbers()));
        item.setEnabled(input.enabled());
        if (id == null) mapper.insert(item);
        else mapper.updateById(item);
        return item.getId();
    }

    public boolean exists(String tenant, Long id) {
        return mapper.exists(tenantList(tenant).eq(IvrCallerNumberList::getId, id));
    }

    public boolean matches(String tenant, Long id, String caller) {
        if (IvrCallerNumbers.normalize(caller) == null) return false;
        var item = mapper.selectOne(tenantList(tenant).eq(IvrCallerNumberList::getId, id)
            .eq(IvrCallerNumberList::getEnabled, true));
        return item != null && IvrCallerNumbers.matches(item.getCallerNumbers(), caller);
    }

    private LambdaQueryWrapper<IvrCallerNumberList> tenantList(String tenant) {
        if (tenant == null || tenant.isBlank()) throw new ServiceException("缺少来电号码库租户");
        return new LambdaQueryWrapper<IvrCallerNumberList>().eq(IvrCallerNumberList::getTenantId, tenant);
    }
}
