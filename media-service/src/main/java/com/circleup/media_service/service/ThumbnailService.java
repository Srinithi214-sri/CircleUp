package com.circleup.media_service.service;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Iterator;
import java.util.Optional;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.imageio.stream.ImageInputStream;
import javax.imageio.stream.ImageOutputStream;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;

import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import lombok.extern.slf4j.Slf4j;

/**
 * Makes a small JPEG preview of an uploaded image with the JDK's ImageIO (JPEG, PNG and GIF;
 * the JDK cannot read WebP). Never throws: if a thumbnail cannot be made, the result is empty and
 * the upload goes on without one.
 */
@Slf4j
@Component
public class ThumbnailService {

    static final int MAX_DIMENSION = 300;
    static final long MAX_PIXELS = 40_000_000L;
    private static final float JPEG_QUALITY = 0.8f;

    /** JPEG bytes of the thumbnail, or empty if the image is unsupported, too large or unreadable. */
    public Optional<byte[]> create(MultipartFile file) {
        try (InputStream in = file.getInputStream();
                ImageInputStream imageIn = new MemoryCacheImageInputStream(in)) {

            Iterator<ImageReader> readers = ImageIO.getImageReaders(imageIn);
            if (!readers.hasNext()) {
                return Optional.empty();
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(imageIn, true, true);
                // Image 0 is the first frame of an animated GIF
                int width = reader.getWidth(0);
                int height = reader.getHeight(0);

                // Checked from the header, before decoding: a small file can decode to gigabytes
                if ((long) width * height > MAX_PIXELS) {
                    log.info("No thumbnail: image is {}x{}, over {} pixels", width, height, MAX_PIXELS);
                    return Optional.empty();
                }

                // Decode at reduced resolution (still at least twice the thumbnail size) to save memory
                ImageReadParam param = reader.getDefaultReadParam();
                int step = Math.max(1, Math.max(width, height) / (2 * MAX_DIMENSION));
                param.setSourceSubsampling(step, step, 0, 0);

                return Optional.of(toJpeg(resize(reader.read(0, param))));
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException e) {
            log.warn("No thumbnail: image could not be processed: {}", e.toString());
            return Optional.empty();
        }
    }

    // Fits the image into MAX_DIMENSION x MAX_DIMENSION, keeping its aspect ratio and never enlarging it.
    // Drawn onto white, because JPEG has no transparency.
    private static BufferedImage resize(BufferedImage source) {
        double scale = Math.min(1.0, (double) MAX_DIMENSION / Math.max(source.getWidth(), source.getHeight()));
        int width = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int height = Math.max(1, (int) Math.round(source.getHeight() * scale));

        BufferedImage thumbnail = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = thumbnail.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            graphics.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
            graphics.setColor(Color.WHITE);
            graphics.fillRect(0, 0, width, height);
            graphics.drawImage(source, 0, 0, width, height, null);
        } finally {
            graphics.dispose();
        }
        return thumbnail;
    }

    private static byte[] toJpeg(BufferedImage image) throws IOException {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("jpeg").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            ImageWriteParam param = writer.getDefaultWriteParam();
            param.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
            param.setCompressionQuality(JPEG_QUALITY);
            writer.setOutput(out);
            writer.write(null, new IIOImage(image, null, null), param);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
