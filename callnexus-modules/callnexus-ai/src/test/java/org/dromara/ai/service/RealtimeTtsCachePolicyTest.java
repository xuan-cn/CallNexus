package org.dromara.ai.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

@org.junit.jupiter.api.Tag("dev")
class RealtimeTtsCachePolicyTest {

    @Test
    void cachesFixedPromptsOpeningsAndClosings() {
        assertTrue(RealtimeTtsCachePolicy.cacheable("请问联系地址？"));
        assertTrue(RealtimeTtsCachePolicy.cacheable("请问具体是什么问题？"));
        assertTrue(RealtimeTtsCachePolicy.cacheable("请问具体的小区名称和门牌号是哪里？"));
        assertTrue(RealtimeTtsCachePolicy.cacheable("好的，请说出您的8位户号，可以分段说。"));
        assertTrue(RealtimeTtsCachePolicy.cacheable("您好，我是西宁供水智能体助手，请说出您的业务诉求。"));
        assertTrue(RealtimeTtsCachePolicy.cacheable("好的，您确认的信息已保存，稍后会进一步核对。请问还有其他需要帮助的吗？"));
        assertTrue(RealtimeTtsCachePolicy.cacheable("感谢您的来电，再见。"));
        assertTrue(RealtimeTtsCachePolicy.cacheable("水费可以到营业厅或线上缴纳。"));
    }

    @Test
    void rejectsCustomerSpecificReplies() {
        assertFalse(RealtimeTtsCachePolicy.cacheable("请核对：电话尾号：5164，联系地址西宁小区一号楼1单元1001，问题描述家里漏水了。对吗？"));
        assertFalse(RealtimeTtsCachePolicy.cacheable("您的户号是12345678，对吗？"));
        assertFalse(RealtimeTtsCachePolicy.cacheable("查询到欠费152.08元。"));
        assertFalse(RealtimeTtsCachePolicy.cacheable("您反映的是西宁小区漏水。"));
        assertFalse(RealtimeTtsCachePolicy.reusable("请核对：电话尾号：5164，联系地址西宁小区一号楼1单元1001。对吗？"));
        assertTrue(RealtimeTtsCachePolicy.reusable("请问联系地址？"));
        assertTrue(RealtimeTtsCachePolicy.reusable("Hello"));
    }
}
