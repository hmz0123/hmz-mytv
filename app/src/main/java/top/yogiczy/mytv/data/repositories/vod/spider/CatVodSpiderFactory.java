package top.yogiczy.mytv.data.repositories.vod.spider;

import com.github.catvod.crawler.Spider;
import com.github.catvod.net.Net;
import com.github.catvod.utils.Local;

/**
 * catvod 站点实例的创建与宿主注入（Java 实现）
 *
 * 与 FongMi/TV 的 JarLoader.newSpider 保持一致：
 * 反射实例化 jar 内的 com.github.catvod.spider.XXX，强转为宿主的 Spider 类型，
 * 再注入 siteKey / net / local 三个宿主上下文（Kotlin 侧对 catvod 的同名字段不可直接赋值）。
 */
final class CatVodSpiderFactory {

    private CatVodSpiderFactory() {
    }

    /** 目标类必须是 catvod Spider 的子类，且由 spider 包的类加载器加载 */
    static Class<?> requireSpiderClass(String className, ClassLoader loader) throws ClassNotFoundException {
        Class<?> clazz = Class.forName(className, true, loader);
        if (!Spider.class.isAssignableFrom(clazz)) {
            throw new IllegalStateException("站点类 " + className + " 不是 catvod Spider 实现（可能是旧版/加固包）");
        }
        return clazz;
    }

    /** 实例化并注入宿主上下文；net 用 [host] 作为 Cookie 回调，local 用内部存储 */
    static Spider newSpider(Class<?> clazz, String siteKey, CatVodHost host) throws Exception {
        Spider spider = (Spider) clazz.getDeclaredConstructor().newInstance();
        spider.siteKey = siteKey;
        spider.net = new Net(host, siteKey);
        spider.local = new Local(siteKey);
        return spider;
    }
}
