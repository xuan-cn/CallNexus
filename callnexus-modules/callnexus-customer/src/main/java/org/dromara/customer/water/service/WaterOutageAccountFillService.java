package org.dromara.customer.water.service;

import com.baomidou.mybatisplus.core.toolkit.Wrappers;
import jakarta.annotation.PreDestroy;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.dromara.common.core.exception.ServiceException;
import org.dromara.customer.water.client.WaterHttpClient;
import org.dromara.customer.water.domain.WaterArrearsOutage;
import org.dromara.customer.water.domain.WaterIntegrationConfig;
import org.dromara.customer.water.domain.WaterOutageAccount;
import org.dromara.customer.water.domain.dto.WaterDtos;
import org.dromara.customer.water.domain.dto.WaterOutageDtos;
import org.dromara.customer.water.mapper.WaterArrearsOutageMapper;
import org.dromara.customer.water.mapper.WaterIntegrationConfigMapper;
import org.dromara.customer.water.mapper.WaterOutageAccountMapper;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

/** 按户号补全停水名单的户名、地址等档案：先查本系统历史名单，再按需查营收。 */
@Slf4j
@Service
@RequiredArgsConstructor
public class WaterOutageAccountFillService {

    private static final String PROFILE_API = "accountProfile";
    private static final int MAX_LOCAL = 20000;
    private static final int MAX_REMOTE = 40;
    private static final long REMOTE_BUDGET_MS = 15000;
    private static final int SLICE = 1000;

    private final WaterOutageAccountMapper accountMapper;
    private final WaterArrearsOutageMapper arrearsMapper;
    private final WaterIntegrationConfigMapper configMapper;
    private final WaterHttpClient httpClient;
    private final ExecutorService pool = Executors.newFixedThreadPool(8, r -> {
        Thread t = new Thread(r, "water-outage-fill");
        t.setDaemon(true);
        return t;
    });

    @Data
    public static class FillRequest {
        private List<String> accountNos = new ArrayList<>();
        private boolean remote;
    }

    @Data
    public static class FillResult {
        private List<WaterOutageDtos.AccountItem> accounts = new ArrayList<>();
        private boolean remoteReady;
        private String message;
    }

    @PreDestroy
    void shutdown() {
        pool.shutdownNow();
    }

    public FillResult fill(FillRequest request) {
        List<String> nos = request == null || request.getAccountNos() == null ? List.of()
            : request.getAccountNos().stream().filter(StringUtils::hasText).map(String::trim).distinct().toList();
        boolean remote = request != null && request.isRemote();
        if (nos.size() > (remote ? MAX_REMOTE : MAX_LOCAL)) {
            throw new ServiceException("单次补全的户号过多");
        }
        WaterIntegrationConfig config = configMapper.selectOne(Wrappers.<WaterIntegrationConfig>lambdaQuery().last("LIMIT 1"));
        FillResult result = new FillResult();
        result.setRemoteReady(config != null && httpClient.endpointEnabled(config, PROFILE_API)
            && httpClient.isRemoteReady(config, PROFILE_API));
        if (nos.isEmpty()) {
            return result;
        }
        if (!remote) {
            result.setAccounts(fillLocal(nos));
        } else if (result.isRemoteReady()) {
            fillRemote(config, nos, result);
        } else {
            result.setMessage("营收用户信息接口未接通");
        }
        return result;
    }

    private List<WaterOutageDtos.AccountItem> fillLocal(List<String> nos) {
        Map<String, WaterOutageDtos.AccountItem> found = new LinkedHashMap<>();
        for (int i = 0; i < nos.size(); i += SLICE) {
            List<String> slice = nos.subList(i, Math.min(i + SLICE, nos.size()));
            accountMapper.selectList(Wrappers.<WaterOutageAccount>lambdaQuery()
                .in(WaterOutageAccount::getAccountNo, slice)
                .and(w -> w.isNotNull(WaterOutageAccount::getAccountName).or().isNotNull(WaterOutageAccount::getAddress))
                .orderByDesc(WaterOutageAccount::getId))
                .forEach(a -> merge(found, a.getAccountNo(), a.getAccountName(), a.getMeterNo(), a.getAddress(), a.getPhone()));
            arrearsMapper.selectList(Wrappers.<WaterArrearsOutage>lambdaQuery()
                .in(WaterArrearsOutage::getAccountNo, slice)
                .orderByDesc(WaterArrearsOutage::getId))
                .forEach(a -> merge(found, a.getAccountNo(), a.getAccountName(), a.getMeterNo(), a.getAddress(), a.getPhone()));
        }
        return new ArrayList<>(found.values());
    }

    private void fillRemote(WaterIntegrationConfig config, List<String> nos, FillResult result) {
        long deadline = System.currentTimeMillis() + REMOTE_BUDGET_MS;
        Map<String, WaterOutageDtos.AccountItem> found = new ConcurrentHashMap<>();
        // 先查少量户号探路，全部失败就不再发起其余请求；不写查询日志，避免计入热线查询统计
        List<Future<?>> futures = new ArrayList<>();
        int probe = Math.min(3, nos.size());
        for (String no : nos.subList(0, probe)) futures.add(submit(config, no, found));
        int failed = 0;
        for (Future<?> f : futures) if (!await(f, deadline)) failed++;
        boolean ok = failed == 0;
        futures.clear();
        if (failed < probe) {
            for (String no : nos.subList(probe, nos.size())) {
                futures.add(submit(config, no, found));
            }
            for (Future<?> f : futures) {
                ok &= await(f, deadline);
            }
        }
        futures.forEach(f -> f.cancel(true));
        nos.forEach(no -> {
            if (found.containsKey(no)) result.getAccounts().add(found.get(no));
        });
        if (!ok) {
            result.setMessage("部分户号查询营收失败");
            if (found.isEmpty()) result.setRemoteReady(false);
        }
    }

    private Future<?> submit(WaterIntegrationConfig config, String no, Map<String, WaterOutageDtos.AccountItem> found) {
        return pool.submit(() -> {
            WaterDtos.AccountProfile p = httpClient.accountProfile(config, no);
            if (p != null) merge(found, no, p.getAccountName(), null, p.getAddress(), p.getReservedPhone());
        });
    }

    private static boolean await(Future<?> f, long deadline) {
        try {
            f.get(Math.max(1, deadline - System.currentTimeMillis()), TimeUnit.MILLISECONDS);
            return true;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("停水名单补全档案失败: {}", e.getMessage());
        }
        f.cancel(true);
        return false;
    }

    private static void merge(Map<String, WaterOutageDtos.AccountItem> found, String no, String name,
                              String meter, String address, String phone) {
        if (!StringUtils.hasText(name) && !StringUtils.hasText(address)) return;
        WaterOutageDtos.AccountItem item = found.computeIfAbsent(no, k -> {
            WaterOutageDtos.AccountItem a = new WaterOutageDtos.AccountItem();
            a.setAccountNo(k);
            return a;
        });
        if (item.getAccountName() == null) item.setAccountName(clip(name, 128));
        if (item.getMeterNo() == null) item.setMeterNo(clip(meter, 64));
        if (item.getAddress() == null) item.setAddress(clip(address, 512));
        if (item.getPhone() == null) item.setPhone(clip(phone, 32));
    }

    private static String clip(String v, int max) {
        if (!StringUtils.hasText(v)) return null;
        String s = v.trim();
        return s.length() > max ? s.substring(0, max) : s;
    }
}
