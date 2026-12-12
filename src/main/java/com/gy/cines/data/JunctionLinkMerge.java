package com.gy.cines.data;

import java.util.ArrayList;
import java.util.List;

/**
 * 把“自动生成的走向”合并进“玩家已有的走向表”。
 *
 * <p>规则：只给**一条走向都没有**的来向补预设。已经配过的来向（哪怕玩家删掉了其中的几条、
 * 或者手工加了几条）原样保留，不会被预设覆盖，也不会把删掉的补回来。</p>
 */
public final class JunctionLinkMerge {

    private JunctionLinkMerge() {
    }

    /**
     * @param existing 玩家现有的走向表（可为空）
     * @param preset   按当前几何算出来的自动预设
     * @param arms     当前路口的来向数
     * @return 合并后的走向表；没有任何新增时返回 {@code existing} 本身
     */
    public static List<String> merge(List<String> existing, List<String> preset, int arms) {
        if (preset == null || preset.isEmpty() || arms < 2) {
            return existing;
        }

        List<String> links = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
        boolean added = false;

        for (int arm = 0; arm < arms; arm++) {
            if (hasLinksFrom(links, arm)) {
                continue;
            }

            for (String link : preset) {
                if (fromArm(link) == arm && !links.contains(link)) {
                    links.add(link);
                    added = true;
                }
            }
        }

        return added ? List.copyOf(links) : existing;
    }

    /** 这个来向是否已经配过走向（哪怕只剩一条） */
    public static boolean hasLinksFrom(List<String> links, int arm) {
        if (links == null) {
            return false;
        }

        for (String link : links) {
            if (fromArm(link) == arm) {
                return true;
            }
        }

        return false;
    }

    /** 从 {@code 进口来向:车道>出口来向:车道} 里取出来向下标；非法返回 -1 */
    public static int fromArm(String link) {
        if (link == null) {
            return -1;
        }

        int colon = link.indexOf(':');

        if (colon <= 0) {
            return -1;
        }

        try {
            return Integer.parseInt(link.substring(0, colon));
        } catch (NumberFormatException exception) {
            return -1;
        }
    }
}