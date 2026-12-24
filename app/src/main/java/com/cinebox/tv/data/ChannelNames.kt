package com.cinebox.tv.data

/**
 * 公开 m3u 列表（例如 iptv-org）里的台名基本都是英文，
 * 这里把常见中文频道名与分区映射成中文，只影响显示，不改动原始条目。
 *
 * 注意：清晰度判定仍然读 [Channel.name] 原始名字里的分辨率后缀，
 * 所以这里只做“显示名”，不覆盖数据。
 */
object ChannelNames {

    /** 分区名，同时决定媒体库里分组的先后顺序 */
    const val SEC_CCTV = "央视"
    const val SEC_SAT = "卫视"
    const val SEC_LOCAL = "地方台"
    const val SEC_HAINAN = "海南"
    const val SEC_HKMO = "港澳台"
    const val SEC_OVERSEA = "海外"
    const val SEC_OTHER = "其它"

    private val KNOWN_SECTIONS = listOf(
        SEC_CCTV, SEC_SAT, SEC_LOCAL, SEC_HAINAN, SEC_HKMO, SEC_OVERSEA, SEC_OTHER
    )

    /** 清单自己写了 group-title 的，优先按它分区（支持自定义清单） */
    fun section(channel: Channel): String {
        val tag = channel.group?.trim().orEmpty()
        // 台名本身就是海南本地台的，就算清单把它写在「卫视 / 地方台 / 其它」组里，
        // 也一律单独归到「海南」分区，保证海南台永远能独立成段
        val isHainanName = channel.name.contains("海南") ||
                channel.name.contains("海口") || channel.name.contains("三沙")
        if (tag.isNotEmpty()) {
            if (tag == SEC_HAINAN) return SEC_HAINAN
            if (isHainanName && (tag == SEC_SAT || tag == SEC_LOCAL ||
                        tag == SEC_OTHER)) return SEC_HAINAN
            if (tag in KNOWN_SECTIONS) return tag
            when {
                tag.contains("海南") || tag.contains("海口") ||
                    tag.contains("三沙") -> return SEC_HAINAN
                tag.contains("央视") || tag.contains("CCTV", true) -> return SEC_CCTV
                tag.contains("卫视") -> return SEC_SAT
                tag.contains("港澳") || tag.contains("香港") ||
                    tag.contains("澳门") || tag.contains("台湾") -> return SEC_HKMO
                tag.contains("海外") || tag.contains("国际") ||
                    tag.contains("外国") -> return SEC_OVERSEA
                tag.contains("地方") -> return SEC_LOCAL
                tag.contains("其它") || tag.contains("其他") -> return SEC_OTHER
            }
        }
        return section(channel.name)
    }

    data class Info(val display: String, val section: String)

    private val TAG_REGEX = Regex("""\[[^\]]*]""")
    private val RES_REGEX = Regex("""\(\s*\d{3,4}[piI]?\s*\)""")
    private val SD_REGEX = Regex("""\(\s*SD\s*\)""", RegexOption.IGNORE_CASE)
    private val SPACES = Regex("""\s+""")

    /** 去掉 [Geo-blocked]、[Not 24/7]、(1080p) 这类附加信息，得到台名主体 */
    fun key(raw: String): String = raw
        .replace(TAG_REGEX, " ")
        .replace(RES_REGEX, " ")
        .replace(SD_REGEX, " ")
        .replace(SPACES, " ")
        .trim()

    private val TABLE: Map<String, Info> = buildMap {
        // ---------------- 央视 ----------------
        fun cctv(k: String, cn: String) = put(k, Info(cn, SEC_CCTV))
        cctv("CCTV+ 1", "CCTV+ 一套")
        cctv("CCTV+ 2", "CCTV+ 二套")
        cctv("CCTV-1", "央视一套")
        cctv("CCTV-1 HD", "央视一套")
        cctv("CCTV-2", "央视二套 财经")
        cctv("CCTV-3", "央视三套 综艺")
        cctv("CCTV-4K HD", "央视4K超高清")
        cctv("CCTV-5+", "央视体育赛事")
        cctv("CCTV-6", "央视六套 电影")
        cctv("CCTV-6 HD", "央视六套 电影")
        cctv("CCTV-7", "央视七套 国防军事")
        cctv("CCTV-8", "央视八套 电视剧")
        cctv("CCTV-8K HD", "央视8K超高清")
        cctv("CCTV-9", "央视九套 纪录")
        cctv("CCTV-10", "央视十套 科教")
        cctv("CCTV-11", "央视十一套 戏曲")
        cctv("CCTV-12", "央视十二套 社会与法")
        cctv("CCTV-13", "央视十三套 新闻")
        cctv("CCTV-13 HD", "央视十三套 新闻")
        cctv("CCTV-14 HD", "央视十四套 少儿")
        cctv("CCTV-15", "央视十五套 音乐")
        cctv("CCTV-16 HD", "央视十六套 奥林匹克")
        cctv("CCTV-17 HD", "央视十七套 农业农村")
        cctv("CCTV-Billiards", "央视台球")
        cctv("CCTV-Culture of Quality SD", "央视精品文化")
        cctv("CCTV-Golf & Tennis", "央视高尔夫网球")
        cctv("CCTV-Health", "央视卫生健康")
        cctv("CCTV-Nostalgia Theater", "央视怀旧剧场")
        cctv("CCTV-Storm Football", "央视风云足球")
        cctv("CCTV-Storm Music", "央视风云音乐")
        cctv("CCTV-Storm Theater", "央视风云剧场")
        cctv("CCTV-The First Theater", "央视第一剧场")
        cctv("CCTV-Weapon & Technology", "央视兵器科技")
        cctv("CCTV-Women's Fashion SD", "央视女性时尚")
        cctv("CCTV-World Geography SD", "央视世界地理")
        cctv("CHC Action", "CHC 动作电影")
        cctv("CHC Home Theater", "CHC 家庭影院")

        // ---------------- 卫视 ----------------
        fun sat(k: String, cn: String) = put(k, Info(cn, SEC_SAT))
        sat("Anhui TV", "安徽卫视")
        sat("Beijing Satellite TV", "北京卫视")
        sat("Beijing Satellite TV HD", "北京卫视")
        sat("Bingtuan Satellite TV", "兵团卫视")
        sat("Dragon TV International", "东方卫视国际")
        sat("Fujian Straits TV", "福建海峡卫视")
        sat("Guangdong Satellite TV", "广东卫视")
        sat("Guizhou TV", "贵州卫视")
        sat("Hebei TV", "河北卫视")
        sat("Heilongjiang TV", "黑龙江卫视")
        sat("Hunan TV", "湖南卫视")
        sat("Jiangsu Satellite TV", "江苏卫视")
        sat("Jiangxi TV", "江西卫视")
        sat("Kangba TV", "康巴卫视")
        sat("Liaoning TV", "辽宁卫视")
        sat("Nei Monggol TV", "内蒙古卫视")
        sat("Ningxia Satellite Channel", "宁夏卫视")
        sat("Qinghai TV", "青海卫视")
        sat("Shandong Satellite TV", "山东卫视")
        sat("Shandong TV", "山东卫视")
        sat("Shenzhen Satellite TV", "深圳卫视")
        sat("Sichuan Satellite TV", "四川卫视")
        sat("Tianjin TV", "天津卫视")
        sat("Xiamen Star TV China", "厦门卫视国际")
        sat("Xinjiang TV 1", "新疆卫视")
        sat("Xizang TV Chinese", "西藏卫视 汉语")
        sat("Xizang TV Tibetan", "西藏藏语卫视")
        sat("Yanbian Satellite TV", "延边卫视")
        sat("Yunnan Satellite TV", "云南卫视")
        sat("Zhejiang Satellite TV", "浙江卫视")

        // ---------------- 地方台 ----------------
        fun loc(k: String, cn: String) = put(k, Info(cn, SEC_LOCAL))
        loc("Anshun Comprehensive News Channel", "安顺综合新闻频道")
        loc("Baicheng TV", "白城电视台")
        loc("BRTV Kaku Childrens Channel", "北京卡酷少儿")
        loc("Changsha News Channel", "长沙新闻频道")
        loc("Chaozhou Public Channel", "潮州公共频道")
        loc("Chifeng Comprehensive News Chanel", "赤峰综合新闻频道")
        loc("Chuxiong News Channel", "楚雄新闻频道")
        loc("Chuzhou News Channel", "滁州新闻频道")
        loc("Chuzhou Public Channel", "滁州公共频道")
        loc("Chuzhou Science & Education Channel", "滁州科教频道")
        loc("Documentary Humanities Channel", "纪实人文频道")
        loc("Dongguan Comprehensive News Channel", "东莞综合新闻频道")
        loc("Dunhuang TV", "敦煌电视台")
        loc("Fujian Children's Channel", "福建少儿频道")
        loc("Fujian Comprehensive Channel", "福建综合频道")
        loc("Golden Eagle Cartoon", "金鹰卡通")
        loc("Guangxi Variety & Travel Channel", "广西综艺旅游频道")
        loc("Guangzhou TV", "广州电视台")
        loc("Harbin Comprehensive News Channel", "哈尔滨综合新闻频道")
        loc("Harbin Movie Channel", "哈尔滨电影频道")
        loc("Hebi News Channel", "鹤壁新闻频道")
        loc("Hezheng TV", "和政电视台")
        loc("Hunan Economy Channel", "湖南经视")
        loc("Hunan Entertainment Channel", "湖南娱乐频道")
        loc("Hunan News Channel", "湖南新闻频道")
        loc("Hunan Politics & Law Channel", "湖南政法频道")
        loc("Hunan Womens Channel", "湖南女性频道")
        loc("Jiangsu City Channel", "江苏城市频道")
        loc("Jiangsu Educational Channel", "江苏教育频道")
        loc("Jiangsu Movie Channel", "江苏电影频道")
        loc("Jiangsu Public & News Channel", "江苏公共新闻频道")
        loc("Jiangsu Sports & Leisure Channel", "江苏体育休闲频道")
        loc("Jiangsu Variety Channel", "江苏综艺频道")
        loc("Jiangxi Children's Channel", "江西少儿频道")
        loc("Jiangxi City Channel", "江西都市频道")
        loc("Jiangxi Economy & Life Channel", "江西经济生活频道")
        loc("Jiangxi Movie Channel", "江西电影频道")
        loc("Jiangxi Public & Agriculture Channel", "江西公共农业频道")
        loc("Jilin City Channel", "吉林都市频道")
        loc("Jilin Lifestyle Channel", "吉林生活频道")
        loc("Jilin Movie Channel", "吉林电影频道")
        loc("Jilin Rural Channel", "吉林乡村频道")
        loc("Jingmen Comprehensive News Channel", "荆门综合新闻频道")
        loc("Jiuquan TV News Comprehensive Channel", "酒泉新闻综合频道")
        loc("Lanzhou Comprehensive News Channel", "兰州综合新闻频道")
        loc("Lanzhou Culture & Tourism Channel", "兰州文旅频道")
        loc("Liangshan TV", "凉山电视台")
        loc("Nanchang News & Generalist Channel", "南昌新闻综合频道")
        loc("Nei Monggol TV 2 Mongolian Culture Channel", "内蒙古蒙语文化频道")
        loc("Pingxiang TV News Channel", "萍乡新闻频道")
        loc("Qianjiang Channel", "潜江频道")
        loc("QTV-1", "青岛电视台1套")
        loc("QTV-2", "青岛电视台2套")
        loc("QTV-3", "青岛电视台3套")
        loc("QTV-4", "青岛电视台4套")
        loc("QTV-5", "青岛电视台5套")
        loc("QTV-6", "青岛电视台6套")
        loc("Shandong TV Agricultural Science Channel", "山东农科频道")
        loc("Shandong TV Children's Channel", "山东少儿频道")
        loc("Shandong TV Life Channel", "山东生活频道")
        loc("Shandong TV Qilu Channel", "山东齐鲁频道")
        loc("Shandong TV Sports Channel", "山东体育频道")
        loc("Shandong TV Variety Channel", "山东综艺频道")
        loc("Shuozhou News Comprehensive Channel", "朔州新闻综合频道")
        loc("Sichuan TV Women and Children Channel", "四川妇女儿童频道")
        loc("Siping TV", "四平电视台")
        loc("Tonghua TV", "通化电视台")
        loc("Xi'an Business Information Channel", "西安商务资讯频道")
        loc("Xi'an Silk Road Channel", "西安丝路频道")
        loc("Xinjiang TV 2", "新疆电视台2套")
        loc("Xinjiang TV 3", "新疆电视台3套")
        loc("Xinjiang TV 5", "新疆电视台5套")
        loc("Xinjiang TV 8", "新疆电视台8套")
        loc("Xuzhou Economic Life Channel", "徐州经济生活频道")
        loc("Yanbian Cinese Comprehensive Channel", "延边综合频道 汉语")
        loc("Yichang Sanxia General Channel", "宜昌三峡综合频道")
        loc("Yichang Sanxia Travel & Life Channel", "宜昌三峡旅游生活频道")
        loc("You Man Cartoon Channel", "优漫卡通")
        loc("Zhejiang Children's Channel", "浙江少儿频道")
        loc("Zhejiang Economic Channel", "浙江经视")
        loc("Zhejiang Education Technology Channel", "浙江教科频道")
        loc("Zhejiang International Channel", "浙江国际频道")
        loc("Zhejiang Minsheng Leisure", "浙江民生休闲")

        // ---------------- 港澳台 ----------------
        fun hk(k: String, cn: String) = put(k, Info(cn, SEC_HKMO))
        hk("Lotus TV", "澳门莲花卫视")
        hk("Pet Club TV", "宠物俱乐部频道")
        hk("TVBS-Asia", "TVBS 亚洲台")
        hk("Beautiful Life TV", "美好生活台")
        hk("CGNTV Chinese", "CGNTV 中文台")
        hk("Taiwan Indigenous TV", "台湾原住民电视台")
        hk("WXTV", "WXTV 综合")
        hk("Jade", "翡翠台")
        hk("Pearl", "明珠台")
        hk("ViuTV", "ViuTV")
        hk("ViuTVsix", "ViuTVsix")
        hk("HOY TV", "HOY TV")
        hk("Phoenix Chinese Channel", "凤凰卫视中文台")
        hk("Phoenix InfoNews Channel", "凤凰卫视资讯台")
        hk("Phoenix Movies Channel", "凤凰卫视电影台")
        hk("Phoenix Hong Kong Channel", "凤凰卫视香港台")
        hk("RTHK TV 31", "香港电者31台")
        hk("RTHK TV 32", "香港电者32台")
        hk("RTHK TV 33", "香港电者33台")
        hk("RTHK TV 34", "香港电者34台")
        hk("RTHK TV 35", "香港电者35台")
        hk("TDM Ou Mun", "澳门广视 澳门台")
        hk("TDM Entertainment", "澳门广视 娱乐台")
        hk("TDM Sports", "澳门广视 体育台")
        hk("TDM-Macau Satellite", "澳门广视 卫星台")
        hk("Canal Macau", "澳门电视台")
        hk("CTi Entertainment", "中天娱乐台")
        hk("CTi Variety", "中天综合台")
        hk("CTi News", "中天新闻台")
        hk("CTS", "华视主频")
        hk("FTV", "民视无线台")
        hk("TTV", "台视主频")
        hk("CTV", "中视主频")

        // ---------------- 其它 ----------------
        fun oth(k: String, cn: String) = put(k, Info(cn, SEC_OTHER))
        oth("ABN China", "ABN 中文台")
        oth("Ando TV", "安多卫视")
        oth("Angel TV Chinese", "天使电视台 中文")
        oth("Bread TV", "面包电视台 Bread TV")
        oth("CETV-1", "中国教育一套")
        oth("CETV-2", "中国教育二套")
        oth("CETV-3", "中国教育三套")
        oth("China Weather Channel", "中国气象频道")
        oth("CND Film Discovery Channel", "CND 电影发现")
        oth("CND Film Middle School Channel", "CND 中学生电影")
        oth("Fengshang Shopping Channel", "风尚购物")
        oth("High Channel TV", "高清频道")
        oth("HomePlus", "HomePlus 购物")
        oth("TV BRICS Chinese", "金砖电视台 中文")
        oth("VoA TV China", "VOA 中文")
    }

    fun info(rawName: String): Info? = TABLE[key(rawName)]

    /** 卡片上显示的台名：有映射用中文，没有就退回去掉分辨率后缀的原名 */
    fun display(rawName: String): String {
        TABLE[key(rawName)]?.let { return it.display }
        val cleaned = key(rawName)
        return cleaned.ifBlank { rawName }
    }

    fun section(rawName: String): String {
        TABLE[key(rawName)]?.let { return it.section }
        val k = key(rawName)
        return when {
            k.startsWith("海南") || k.startsWith("海口") || k.startsWith("三沙") -> SEC_HAINAN
            k.startsWith("CCTV") || k.startsWith("CHC") -> SEC_CCTV
            k.contains("Satellite", true) || k.contains("卫视") -> SEC_SAT
            else -> SEC_LOCAL
        }
    }

    fun sectionRank(section: String): Int = when (section) {
        SEC_CCTV -> 0
        SEC_SAT -> 1
        SEC_LOCAL -> 2
        SEC_HAINAN -> 3
        SEC_HKMO -> 4
        SEC_OVERSEA -> 5
        else -> 6
    }
}
