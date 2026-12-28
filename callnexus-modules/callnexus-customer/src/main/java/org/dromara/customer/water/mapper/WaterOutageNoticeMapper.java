package org.dromara.customer.water.mapper;

import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.dromara.common.mybatis.core.mapper.BaseMapperPlus;
import org.dromara.customer.water.domain.WaterOutageNotice;

import java.util.List;

public interface WaterOutageNoticeMapper extends BaseMapperPlus<WaterOutageNotice, WaterOutageNotice> {
    String PUBLIC_LOCATION_MATCH = """
        FROM cc_water_outage_location l
        JOIN cc_water_outage_notice n ON n.id = l.notice_id AND n.tenant_id = l.tenant_id
        WHERE l.tenant_id = #{tenantId} AND l.lookup_name = #{location}
          AND n.deleted = 0 AND n.visibility = 'EXTERNAL'
          AND n.template_code IN ('PLANNED', 'TEMPORARY')
          AND (
            (n.status = 'ACTIVE' AND n.publish_status = 'PUBLISHED' AND NULLIF(TRIM(n.announce_body), '') IS NOT NULL)
            OR (n.status IN ('RESTORED', 'ARCHIVED') AND n.restore_publish_status = 'PUBLISHED' AND NULLIF(TRIM(n.restore_announce_body), '') IS NOT NULL)
          )
        """;

    @Select("SELECT notice_no FROM cc_water_outage_notice WHERE tenant_id = #{tenantId} AND notice_no LIKE CONCAT(#{prefix}, '%') ORDER BY CHAR_LENGTH(notice_no) DESC, notice_no DESC LIMIT 1")
    String findLatestNoticeNo(@Param("tenantId") String tenantId, @Param("prefix") String prefix);

    @Select("SELECT DISTINCT l.location_key " + PUBLIC_LOCATION_MATCH + " ORDER BY l.location_key LIMIT 2")
    List<String> findPublicLocationKeys(@Param("tenantId") String tenantId, @Param("location") String location);

    @Select("SELECT CASE WHEN n.status IN ('RESTORED', 'ARCHIVED') THEN n.restore_announce_body ELSE n.announce_body END " + PUBLIC_LOCATION_MATCH
        + " AND l.location_key = #{locationKey} ORDER BY CASE WHEN n.status = 'ACTIVE' AND n.start_time <= CURRENT_TIMESTAMP THEN 0 WHEN n.status = 'ACTIVE' THEN 1 ELSE 2 END, n.start_time DESC, n.id DESC LIMIT 1")
    String findPublicAnnouncementForLocation(@Param("tenantId") String tenantId, @Param("location") String location,
                                             @Param("locationKey") String locationKey);

    @Select("""
        SELECT CASE WHEN n.status IN ('RESTORED', 'ARCHIVED') THEN n.restore_announce_body ELSE n.announce_body END
        FROM cc_water_outage_notice n
        WHERE n.tenant_id = #{tenantId} AND n.deleted = 0
          AND n.visibility = 'EXTERNAL'
          AND (
            (n.status = 'ACTIVE' AND n.publish_status = 'PUBLISHED')
            OR (n.status IN ('RESTORED', 'ARCHIVED') AND n.restore_publish_status = 'PUBLISHED')
          )
          AND EXISTS (
              SELECT 1 FROM cc_water_outage_account a
              WHERE a.tenant_id = #{tenantId} AND a.deleted = 0 AND a.notice_id = n.id AND a.account_no = #{accountNo}
          )
        ORDER BY CASE WHEN n.status = 'ACTIVE' AND n.start_time <= CURRENT_TIMESTAMP THEN 0 WHEN n.status = 'ACTIVE' THEN 1 ELSE 2 END, n.start_time DESC, n.id DESC
        LIMIT 1
        """)
    String findPublicAnnouncementForAccount(@Param("tenantId") String tenantId, @Param("accountNo") String accountNo);
}
