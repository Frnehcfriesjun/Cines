package com.gy.cines.traffic;

import com.gy.cines.Cines;

/**
 * 交通模拟的线程与状态交换。
 *
 * 模拟只跑在服务端，并且单独开一条线程（{@code cines-traffic}），
 * 不占服务端主线程的时间：主线程只管把道路数据做成 {@link TrafficWorld} 快照丢进来，
 * 模拟线程按固定步长读快照、算一帧、把 {@link TrafficFrame} 整个换出去。
 *
 * 两边只通过 volatile 引用交换不可变对象，没有共享可变状态，所以不需要锁。
 *
 * 真正的模拟公式（生成车辆、跟车、路口让行、选路）都在 {@link TrafficEngine} 里，
 * 这里只负责线程生命周期和快照 / 帧的交换。
 */
public final class TrafficSimulation {

    private static final String THREAD_NAME = "cines-traffic";

    /** 一步的时间：和服务端 20 tps 对齐 */
    private static final long STEP_MILLIS = 50L;

    private static Thread thread;
    private static volatile boolean running;

    /** 最新的道路快照，由服务端主线程写 */
    private static volatile TrafficWorld world = TrafficWorld.EMPTY;

    /** 最新的一帧模拟结果，由模拟线程写 */
    private static volatile TrafficFrame frame = TrafficFrame.EMPTY;

    /** 模拟公式；只被模拟线程访问 */
    private static final TrafficEngine ENGINE = new TrafficEngine();

    private TrafficSimulation() {
    }

    /** 启动模拟线程；已经在跑就什么都不做 */
    public static synchronized void start() {
        if (thread != null) {
            return;
        }

        running = true;
        thread = new Thread(TrafficSimulation::loop, THREAD_NAME);
        thread.setDaemon(true);
        thread.start();

        Cines.LOGGER.info("Traffic simulation thread started");
    }

    /** 停止模拟线程并等它退出；服务端关闭时调用 */
    public static synchronized void stop() {
        if (thread == null) {
            return;
        }

        running = false;
        thread.interrupt();

        try {
            thread.join(1000L);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }

        thread = null;
        world = TrafficWorld.EMPTY;
        frame = TrafficFrame.EMPTY;
        ENGINE.reset();

        Cines.LOGGER.info("Traffic simulation thread stopped");
    }

    public static boolean isRunning() {
        return running;
    }

    /** 由服务端主线程调用：换上一份新的道路快照 */
    public static void publish(TrafficWorld snapshot) {
        world = snapshot;
    }

    /** 由服务端主线程调用：按配置打开 / 关闭交通 */
    public static void setEnabled(boolean enabled) {
        ENGINE.setEnabled(enabled);
    }

    /** 由服务端主线程调用：按配置调整车辆密度（百分比） */
    public static void setDensityPercent(int percent) {
        ENGINE.setDensityPercent(percent);
    }

    /** 由服务端主线程调用：按配置调整每维度车辆上限 */
    public static void setMaxVehicles(int maxVehicles) {
        ENGINE.setMaxVehicles(maxVehicles);
    }

    /** 由服务端主线程调用：同步游戏内时间，用来做早晚高峰 */
    public static void setTimeOfDay(long dayTime) {
        ENGINE.setTimeOfDay(dayTime);
    }

    /** 由服务端主线程调用：红绿灯的绿灯 / 黄灯时长（秒） */
    public static void setSignalTiming(double greenSeconds, double yellowSeconds) {
        ENGINE.setSignalTiming(greenSeconds, yellowSeconds);
    }

    public static boolean isEnabled() {
        return ENGINE.isEnabled();
    }

    public static int densityPercent() {
        return ENGINE.densityPercent();
    }

    public static int maxVehicles() {
        return ENGINE.maxVehicles();
    }

    /** 最新的一帧结果；还没有模拟数据时返回空帧 */
    public static TrafficFrame frame() {
        return frame;
    }

    /**
     * 当前模拟里的车辆总数（所有维度），给调试命令用。
     *
     * 读的是已经发布的不可变帧，不直接碰模拟线程的车辆表，避免和线程抢数据。
     */
    public static int vehicleCount() {
        return frame.vehicles().size();
    }

    private static void loop() {
        long previous = System.nanoTime();

        while (running) {
            long now = System.nanoTime();
            double measured = (now - previous) / 1_000_000_000.0D;
            previous = now;

            // 线程被系统挂起时不要一步跳出去几个方块，把单步时间夹在一个安全范围里
            double seconds = Math.min(Math.max(measured, 0.005D), 0.1D);

            frame = ENGINE.step(world, seconds);

            try {
                Thread.sleep(STEP_MILLIS);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                break;
            }
        }
    }
}
