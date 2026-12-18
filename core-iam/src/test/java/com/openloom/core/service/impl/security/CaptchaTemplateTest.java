package com.openloom.core.service.impl.security;

import cloud.tianai.captcha.application.TACBuilder;
import cloud.tianai.captcha.application.vo.ImageCaptchaVO;
import cloud.tianai.captcha.validator.impl.BasicCaptchaTrackValidator;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import com.openloom.core.service.impl.security.CaptchaService;

/**
 * 滑块模板资产的像素级校验与生成冒烟测试。
 *
 * <p>自绘模板是纯图片资产，画空、画歪、路径写错都无法在编译期发现：
 * 此处按「形状存在（alpha>100 面积占比合理）+ active/fixed 轮廓对齐（IoU）」
 * 逐套钉死资产质量；再用与生产装配同源的注册方法做生成冒烟，
 * 保证模板池中任意一套被随机选中时都能正常出图。</p>
 */
class CaptchaTemplateTest {

    /** 自备背景图尺寸（captcha/backgrounds，随生成图一并校验） */
    private static final int BG_WIDTH = 600;
    private static final int BG_HEIGHT = 360;
    /** 自绘模板画布尺寸（与内置模板一致） */
    private static final int TPL_SIZE = 110;

    @Test
    void templateAssetsAreValid() throws Exception {
        for (var name : CaptchaService.SLIDER_TEMPLATES) {
            for (var file : new String[]{"active.png", "fixed.png"}) {
                var img = readTemplateImage(name, file);
                assertEquals(TPL_SIZE, img.getWidth(), name + "/" + file + " 宽度");
                assertEquals(TPL_SIZE, img.getHeight(), name + "/" + file + " 高度");
                assertTrue(img.getColorModel().hasAlpha(), name + "/" + file + " 必须带透明通道");
                double ratio = shapeRatio(img);
                //占比兜底：防全透明（未绘制）与全实心（蒙版画成整图）两类画错
                assertTrue(ratio > 0.08 && ratio < 0.85,
                        name + "/" + file + " 形状占比异常: " + ratio);
            }
        }
    }

    @Test
    void activeAndFixedShapesAreAligned() throws Exception {
        for (var name : CaptchaService.SLIDER_TEMPLATES) {
            var active = readTemplateImage(name, "active.png");
            var fixed = readTemplateImage(name, "fixed.png");
            double iou = intersectionOverUnion(active, fixed);
            //裁剪蒙版取决于fixed轮廓、拖动块显示取决于active轮廓，轮廓错位会导致拖块与凹槽不贴合
            assertTrue(iou >= 0.8, name + " active/fixed 形状对齐度不足: IoU=" + iou);
        }
    }

    @Test
    void allTemplatesCanGenerate() {
        var application = buildApplication();
        for (int i = 0; i < 10; i++) {
            var resp = application.generateCaptcha("SLIDER");
            assertTrue(resp.isSuccess(), "第" + i + "次生成失败");
            ImageCaptchaVO vo = resp.getData();
            assertNotNull(vo.getBackgroundImage());
            assertNotNull(vo.getTemplateImage());
            assertTrue(vo.getBackgroundImage().startsWith("data:image"), "背景图应为data-uri格式");
            assertEquals(BG_WIDTH, vo.getBackgroundImageWidth());
            assertEquals(BG_HEIGHT, vo.getBackgroundImageHeight());
            assertEquals(TPL_SIZE, vo.getTemplateImageWidth());
            assertEquals(BG_HEIGHT, vo.getTemplateImageHeight());
        }
    }

    /**
     * 按生产同源方法装配验证码应用（不接容器：默认内存缓存/资源存储即可满足生成）
     *
     * @return 验证码应用实例
     */
    private static cloud.tianai.captcha.application.ImageCaptchaApplication buildApplication() {
        var builder = TACBuilder.builder()
                .addDefaultTemplate()
                .setValidator(new BasicCaptchaTrackValidator(0.05f));
        CaptchaService.registerBackgrounds(builder);
        CaptchaService.registerSliderTemplates(builder);
        return builder.build();
    }

    private static BufferedImage readTemplateImage(String name, String file) throws Exception {
        var path = "captcha/templates/" + name + "/" + file;
        try (InputStream in = CaptchaTemplateTest.class.getClassLoader().getResourceAsStream(path)) {
            assertNotNull(in, "资源缺失: " + path);
            var img = ImageIO.read(in);
            assertNotNull(img, "图片无法解析: " + path);
            return img;
        }
    }

    private static double shapeRatio(BufferedImage img) {
        int shaped = 0;
        for (int y = 0; y < img.getHeight(); y++) {
            for (int x = 0; x < img.getWidth(); x++) {
                if (alpha(img, x, y) > 100) {
                    shaped++;
                }
            }
        }
        return (double) shaped / (img.getWidth() * img.getHeight());
    }

    private static double intersectionOverUnion(BufferedImage a, BufferedImage b) {
        int inter = 0;
        int union = 0;
        for (int y = 0; y < a.getHeight(); y++) {
            for (int x = 0; x < a.getWidth(); x++) {
                boolean inA = alpha(a, x, y) > 100;
                boolean inB = alpha(b, x, y) > 100;
                if (inA && inB) {
                    inter++;
                }
                if (inA || inB) {
                    union++;
                }
            }
        }
        return (double) inter / union;
    }

    private static int alpha(BufferedImage img, int x, int y) {
        return (img.getRGB(x, y) >>> 24) & 0xff;
    }

}
