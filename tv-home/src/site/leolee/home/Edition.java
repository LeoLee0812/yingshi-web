package site.leolee.home;

/** 这一版给谁用。家庭版打包时换成 family/ 里的同名文件 */
final class Edition {
    /** 家庭版：只有风景、时钟天气和应用，没有照片墙、主题和韩语 */
    static final boolean FAMILY = false;
    /** 联网时报的名字 */
    static final String AGENT = "our-album-tv";

    private Edition() { }
}
