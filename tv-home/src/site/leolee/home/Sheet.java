package site.leolee.home;

import android.view.View;

/** 盖在桌面上面的一层：看大图、控制中心、选主题、应用菜单。开着的时候遥控器全归它 */
interface Sheet extends Remote.Target {
    View view();

    /** 收起来：自己把退场动画放完，再从 host 上拿掉 */
    void close();

    /** 谁挂着这一层：桌面，或者按键守护（浮在别的 App 上时） */
    interface Host {
        void drop(Sheet s);
        /** 打开别的 App 或页面，顺手把这一层收掉 */
        void leave(Runnable open);
        /** 把后面压暗到几成亮（1 是原样）。压不了就返回 false，面板自己垫一层黑的 */
        boolean shade(float light, long ms);
    }
}
