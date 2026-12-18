package com.openloom.core.domain.log;

import lombok.Data;

@Data
public class IpAddrResult {
    private String ip;
    private String pro;//省
    private String proCode;//全国省市县地区代码-省
    private String city;//城市
    private String cityCode;//全国省市县地区代码-市
    private String region;//区县
    private String regionCode;//全国省市县地区代码-区县
    private String addr;//详细地址
    private String regionNames;//全全国省市县名称
    private String err;//错误信息
}
