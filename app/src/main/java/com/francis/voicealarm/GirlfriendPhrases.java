package com.francis.voicealarm;

import java.util.Random;

/**
 * 女友专属版（小葡萄）俏皮话与内置语音切片映射助手
 */
public final class GirlfriendPhrases {

    private static final Random RANDOM = new Random();

    public static final class Entry {
        public final String clipName;
        public final String text;
        public final String shortLabel;

        Entry(String clipName, String text, String shortLabel) {
            this.clipName = clipName;
            this.text = text;
            this.shortLabel = shortLabel;
        }
    }

    public static final Entry[] ENTRIES = {
            new Entry("gf_0", "又是小葡萄爱老公的一天", "又是小葡萄爱老公的一天"),
            new Entry("gf_1", "老公亲亲小葡萄", "老公亲亲小葡萄"),
            new Entry("gf_2", "小葡萄起床啦，今天也要被老公宠上天", "小葡萄起床啦"),
            new Entry("gf_3", "懒虫小葡萄快醒醒，老公在想你啦", "懒虫快醒醒"),
            new Entry("gf_4", "再不起床，老公就要来偷亲小葡萄啦", "偷亲小葡萄"),
            new Entry("gf_5", "早安小葡萄，今天也要开开心心贴贴哦", "早安贴贴"),
            new Entry("gf_6", "报告老公，小葡萄今天也是超级可爱的一天", "今天也超级可爱"),
            new Entry("gf_7", "小葡萄电量已充满，准备出发爱老公", "电量已充满"),
            new Entry("gf_8", "记得喝水水哦，小葡萄要照顾好自己呀", "记得喝水水"),
            new Entry("gf_9", "小葡萄辛苦啦，奖励一个大大抱抱", "奖励大大抱抱"),
            new Entry("gf_10", "贴贴抱抱，老公最喜欢小葡萄啦", "贴贴抱抱"),
            new Entry("gf_11", "晚安小葡萄，梦里也要和老公贴贴哦", "晚安贴贴")
    };

    private GirlfriendPhrases() {}

    public static boolean isGirlfriendEdition() {
        return BuildConfig.IS_GIRLFRIEND_EDITION;
    }

    public static Entry pickRandomEntry() {
        return ENTRIES[RANDOM.nextInt(ENTRIES.length)];
    }

    public static Entry getEntry(int index) {
        int safe = ((index % ENTRIES.length) + ENTRIES.length) % ENTRIES.length;
        return ENTRIES[safe];
    }

    /**
     * 若在女友版下输入了对应的俏皮话或快捷短语，直接返回内置高保真 WAV 切片名，0ms 必响
     */
    public static String matchExactClipName(String label) {
        if (!isGirlfriendEdition() || label == null) {
            return null;
        }
        String t = label.trim();
        if (t.isEmpty()) {
            return null;
        }
        for (Entry entry : ENTRIES) {
            if (entry.text.equals(t) || entry.shortLabel.equals(t)) {
                return entry.clipName;
            }
        }
        if (t.contains("爱老公的一天")) return "gf_0";
        if (t.contains("亲亲小葡萄")) return "gf_1";
        if (t.contains("偷亲")) return "gf_4";
        if (t.contains("懒虫")) return "gf_3";
        if (t.contains("超级可爱")) return "gf_6";
        if (t.contains("电量")) return "gf_7";
        if (t.contains("喝水")) return "gf_8";
        if (t.contains("抱抱") && !t.contains("贴贴")) return "gf_9";
        if (t.contains("晚安")) return "gf_11";
        if (t.contains("贴贴")) return "gf_10";
        return null;
    }

    public static String getQuickChipValue(int index) {
        return getEntry(index).text;
    }
}
