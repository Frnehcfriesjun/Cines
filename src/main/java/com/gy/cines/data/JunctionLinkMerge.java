package com.gy.cines.data;

import java.util.ArrayList;
import java.util.List;

/**
 * 把“自动生成的走向”合并进“玩家已有的走向表”。
 *
 * <p>只给**这次新接上来的来向**补走向：新来向作为进口的连接（它去别的路），以及别的路通向新来向的连接
 * （作为出口）。老来向之间已有的连接（包括玩家删掉的、玩家自己加的）一律不动，所以不会把玩家删掉的补回来。</p>
 *
 * <p>“哪些来向是新的”靠 {@link Junction#armCount()} 判断——它记录上一次生成时的来向数。
 * 老存档没有这个字段时退回按“走向表里出现过的最大来向下标”推断。</p>
 */
public final class JunctionLinkMerge {

    private JunctionLinkMerge() {
    }

    /**
     * @param existing    玩家现有的走向表（可为空）
     * @param preset      按当前几何算出来的自动预设
     * @param arms        当前路口的来向数
     * @param knownArms   上一次生成时的来向数；≤0 表示未知（老存档）
     * @return 合并后的走向表；没有任何新增时返回 {@code existing} 本身
     */
    public static List<String> merge(List<String> existing, List<String> preset, int arms, int knownArms) {
        if (preset == null || preset.isEmpty() || arms < 2) {
            return existing;
        }

        List<String> links = existing == null ? new ArrayList<>() : new ArrayList<>(existing);
        int firstNew = knownArms > 0 ? knownArms : maxReferencedArm(links);
        boolean added = false;

        for (String link : preset) {
            int from = fromArm(link);
            int to = toArm(link);

            if (from < 0 || to < 0) {
                continue;
            }

            // 只处理“涉及新来向”的连接：新来向当进口，或者别的路通向新来向当出口。
            if (from < firstNew && to < firstNew) {
                continue;
            }

            if (!links.contains(link)) {
                links.add(link);
                added = true;
            }
        }

        return added ? List.copyOf(links) : existing;
    }

    /** 走向表里出现过的最大来向下标 +1（空表返回 0） */
    public static int maxReferencedArm(List<String> links) {
        int max = -1;

        if (links == null) {
            return 0;
        }

        for (String link : links) {
            max = Math.max(max, fromArm(link));
            max = Math.max(max, toArm(link));
        }

        return max + 1;
    }

    /** 从 {@code 进口来向:车道>出口来向:车道} 里取出进口来向下标；非法返回 -1 */
    public static int fromArm(String link) {
        return armAt(link, 0);
    }

    /** 从 {@code 进口来向:车道>出口来向:车道} 里取出出口来向下标；非法返回 -1 */
    public static int toArm(String link) {
        if (link == null) {
            return -1;
        }

        int arrow = link.indexOf('>');

        if (arrow < 0) {
            return -1;
        }

        return armAt(link, arrow + 1);
    }

    private static int armAt(String link, int offset) {
        if (link == null || offset < 0 || offset >= link.length()) {
            return -1;
        }

        int colon = link.indexOf(':', offset);

        if (colon <= offset) {
            return -1;
        }

        try {
            return Integer.parseInt(link.substring(offset, colon));
        } catch (NumberFormatException exception) {
            return -1;
        }
    }
}
