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
    const val SEC_FAV = "收藏"
    const val SEC_CCTV = "央视"
    const val SEC_SAT = "卫视"
    const val SEC_ULTRA = "超高清"
    const val SEC_MOVIE = "电影"
    const val SEC_STAR_MOVIES = "明星轮播"
    const val SEC_KIDS = "少儿"
    const val SEC_HAINAN = "海南地区"
    const val SEC_DRAMA = "电视剧"
    const val SEC_LOCAL = "地方台"
    const val SEC_HKMO = "港澳台"
    const val SEC_OVERSEA = "海外"
    const val SEC_OTHER = "其它"

    val KNOWN_SECTIONS = listOf(
        SEC_CCTV, SEC_SAT, SEC_ULTRA, SEC_MOVIE, SEC_STAR_MOVIES, SEC_KIDS, SEC_HAINAN, SEC_DRAMA,
        SEC_LOCAL, SEC_HKMO, SEC_OVERSEA, SEC_OTHER
    )

    /** 已实测可播放的明星电影轮播入口；播放失败时由播放器切换备用地址。 */
    val STAR_ROTATION_CHANNELS = listOf(
        // 明星轮播：均为 M3U8 直播轮播入口；每个频道保留多个入口，播放器失败后自动切换。
        // 2026-12-27 实测：播放列表可返回，且 TS 分片返回 200/206 video/mp2t；部分入口偶发 503/超时，需靠备用地址和巡检替换。
        Triple("周星驰轮播", "http://173.208.234.146/live/vlzxc.m3u8", "周星驰"),
        Triple("周星驰轮播备用", "http://198.204.228.26/live/lbzxc.m3u8", "周星驰"),
        Triple("周星驰轮播备用2", "http://107.150.60.122/live/lbzxc.m3u8", "周星驰"),
        Triple("成龙轮播", "http://173.208.234.146/live/vlcl.m3u8", "成龙"),
        Triple("成龙轮播备用", "http://192.151.150.154/live/lbcl.m3u8", "成龙"),
        Triple("成龙轮播备用2", "http://107.150.60.122/live/lbcl.m3u8", "成龙"),
        Triple("林正英轮播", "http://173.208.234.146/live/vllzy.m3u8", "林正英"),
        Triple("林正英轮播备用", "http://107.150.60.122/live/lblzy.m3u8", "林正英"),
        Triple("洪金宝轮播", "http://173.208.234.146/live/vlhjb.m3u8", "洪金宝"),
        Triple("刘德华轮播", "http://173.208.234.146/live/vlldh.m3u8", "刘德华")
    )

    /** 是否为内置分区（用于判断当前选中分类是否仍有效） */
    fun isKnownSection(section: String): Boolean = section in KNOWN_SECTIONS

    /** 台名里带超清/4K/8K 标识的，归「超高清」组（真 4K 保留，假 4K 已在清单侧剔除） */
    private fun looksUltra(raw: String): Boolean {
        val k = raw.lowercase()
        return k.contains("4k") || k.contains("8k") || k.contains("超清") ||
            k.contains("uhd") || k.contains("ultra hd")
    }

    private fun looksMovie(raw: String): Boolean {
        val k = raw.lowercase()
        return k.contains("电影") || k.contains("影院") || k.contains("chc") ||
            k.contains("院线")
    }

    private fun looksDrama(raw: String): Boolean {
        val k = raw.lowercase()
        return k.contains("剧场") || k.contains("电视剧") || k.contains("连续剧")
    }

    /** 少儿/卡通/动画/动漫/儿童类频道（含卡酷、金鹰卡通、嘉佳、优漫、炫动、哈哈等台名） */
    private fun looksKids(raw: String): Boolean {
        val k = raw.lowercase()
        return k.contains("少儿") || k.contains("卡通") || k.contains("动画") ||
            k.contains("动漫") || k.contains("儿童") || k.contains("kids") ||
            k.contains("卡酷") || k.contains("嘉佳") || k.contains("优漫") ||
            k.contains("炫动") || k.contains("哈哈")
    }

    /** 关键词二次归类：地方台/其它里的少儿、电影、剧集、超清台单独成组；央视/卫视/海南不拆；少儿优先于电影/剧场 */
    private fun refine(raw: String, base: String): String {
        if (looksUltra(raw)) return SEC_ULTRA
        if (base == SEC_LOCAL || base == SEC_OTHER) {
            if (looksKids(raw)) return SEC_KIDS
            if (looksMovie(raw)) return SEC_MOVIE
            if (looksDrama(raw)) return SEC_DRAMA
        }
        return base
    }

    /** 清单自己写了 group-title 的，优先按它分区（支持自定义清单） */
    fun section(channel: Channel): String {
        val tag = channel.group?.trim().orEmpty()
        // 台名本身就是海南本地台的，就算清单把它写在「卫视 / 地方台 / 其它」组里，
        // 也一律单独归到「海南地区」分组，保证海南台永远能独立成段
        val isHainanName = channel.name.contains("海南") ||
                channel.name.contains("海口") || channel.name.contains("三沙")
        if (tag.isNotEmpty()) {
            if (isHainanName && (tag == SEC_SAT || tag == SEC_LOCAL ||
                        tag == SEC_OTHER || tag == SEC_MOVIE || tag == SEC_DRAMA)) return SEC_HAINAN
            if (tag == SEC_HAINAN) return SEC_HAINAN
            val base = when {
                tag in KNOWN_SECTIONS -> tag
                tag.contains("海南") || tag.contains("海口") ||
                    tag.contains("三沙") -> SEC_HAINAN
                tag.contains("央视") || tag.contains("CCTV", true) -> SEC_CCTV
                tag.contains("卫视") -> SEC_SAT
                tag.contains("超清") || tag.contains("4K", true) || tag.contains("8K", true) -> SEC_ULTRA
                tag.contains("少儿") || tag.contains("卡通") || tag.contains("动画") ||
                    tag.contains("动漫") || tag.contains("儿童") || tag.contains("kids", true) -> SEC_KIDS
                tag.contains("电影") || tag.contains("影院") -> SEC_MOVIE
                tag.contains("电视剧") || tag.contains("剧场") -> SEC_DRAMA
                tag.contains("港澳") || tag.contains("香港") ||
                    tag.contains("澳门") || tag.contains("台湾") -> SEC_HKMO
                tag.contains("海外") || tag.contains("国际") ||
                    tag.contains("外国") -> SEC_OVERSEA
                tag.contains("地方") -> SEC_LOCAL
                tag.contains("其它") || tag.contains("其他") -> SEC_OTHER
                else -> SEC_LOCAL
            }
            return refine(channel.name, base)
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
        TABLE[key(rawName)]?.let { return refine(rawName, it.section) }
        val k = key(rawName)
        val base = when {
            k.startsWith("海南") || k.startsWith("海口") || k.startsWith("三沙") -> SEC_HAINAN
            k.startsWith("CCTV") || k.startsWith("CHC") -> SEC_CCTV
            k.contains("Satellite", true) || k.contains("卫视") -> SEC_SAT
            looksKids(k) -> SEC_KIDS
            else -> SEC_LOCAL
        }
        return refine(rawName, base)
    }

    fun sectionLabel(section: String): String = when (section) {
        SEC_HAINAN -> "海南地区"
        SEC_STAR_MOVIES -> "明星轮播"
        else -> section
    }

    fun sectionRank(section: String): Int = when (section) {
        SEC_FAV -> 0
        SEC_CCTV -> 1
        SEC_SAT -> 2
        SEC_ULTRA -> 3
        SEC_MOVIE -> 4
        SEC_STAR_MOVIES -> 5
        SEC_KIDS -> 6
        SEC_HAINAN -> 7
        SEC_DRAMA -> 8
        SEC_LOCAL -> 9
        SEC_HKMO -> 10
        SEC_OVERSEA -> 11
        else -> 12
    }

    /**
     * 同一分区内的频道排序。央视先按常规 CCTV-1～17 排，
     * CCTV+、4K/8K、风云、付费/专题等扩展频道统一后置，避免 101 段被扩展台占满。
     */
    fun channelOrder(channel: Channel): Pair<Int, String> {
        val raw = channel.name.trim()
        val key = key(raw)
        val display = display(raw)
        if (section(channel) != SEC_CCTV) return Pair(0, display)

        val upper = key.uppercase()
        val mainNumber = Regex("""CCTV-?(\d{1,2})(?:\s*HD)?$""", RegexOption.IGNORE_CASE)
            .find(key)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val sportsPlus = upper == "CCTV-5+"
        val isRegularMain = mainNumber != null && mainNumber in 1..17
        val isExtension = upper.startsWith("CCTV+") ||
            upper.contains("4K") || upper.contains("8K") ||
            upper.contains("CGTN") || !isRegularMain || sportsPlus

        return if (isExtension) {
            Pair(1, display)
        } else {
            Pair(0, "%02d_%s".format(mainNumber ?: 99, display))
        }
    }

    /**
     * 频道号分段（对齐参照应用）：央视 101 起、卫视 50 起、超高清 201 起、电影 401 起、
     * 少儿 1001 起、海南地区 6002 起、电视剧 301 起、地方台 501 起、港澳台 701 起、海外 801 起、
     * 明星轮播 1201 起、其它 901 起；收藏按最近播放顺序 1 起。index 为该分组内从 0 开始的序号。
     */
    fun channelNumber(section: String, index: Int): Int = when (section) {
        SEC_FAV -> index + 1
        SEC_CCTV -> 101 + index
        SEC_SAT -> 50 + index
        SEC_ULTRA -> 201 + index
        SEC_MOVIE -> 401 + index
        SEC_KIDS -> 1001 + index
        SEC_HAINAN -> 6002 + index
        SEC_DRAMA -> 301 + index
        SEC_LOCAL -> 501 + index
        SEC_HKMO -> 701 + index
        SEC_OVERSEA -> 801 + index
        SEC_STAR_MOVIES -> 1201 + index
        else -> 901 + index
    }
}
