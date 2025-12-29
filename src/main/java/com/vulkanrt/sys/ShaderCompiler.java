package com.vulkanrt.sys;

import com.vulkanrt.VulkanRTMod;
import org.lwjgl.util.shaderc.Shaderc;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.io.InputStream;
import java.io.IOException;
import java.io.ByteArrayOutputStream;

import static org.lwjgl.util.shaderc.Shaderc.*;

public class ShaderCompiler {
    
    /**
     * Compile shader with auto-detected shader kind from file extension
     */
    public static ByteBuffer compileShader(String resourcePath) {
        int kind = detectShaderKind(resourcePath);
        return compileShader(resourcePath, kind);
    }
    
    /**
     * Compile shader with explicit kind
     */
    public static ByteBuffer compileShader(String resourcePath, int kind) {
        VulkanRTMod.LOGGER.info("Compiling shader: " + resourcePath + " with Kind: " + getKindName(kind));
        
        String sourceCode = readResource(resourcePath);
        if (sourceCode == null) {
            throw new RuntimeException("Shader file not found in resources: " + resourcePath);
        }
        
        // --- BOM/Encoding Fix ---
        if (sourceCode.startsWith("\uFEFF")) {
            sourceCode = sourceCode.substring(1);
        }
        
        sourceCode = sourceCode.trim();
        
        if (!sourceCode.startsWith("#version")) {
            VulkanRTMod.LOGGER.warn("Shader source does not start with #version! Prepending #version 460.");
            sourceCode = "#version 460\n" + sourceCode;
        }

        long compiler = shaderc_compiler_initialize();
        if (compiler == 0) {
            throw new RuntimeException("Failed to initialize shaderc compiler");
        }
        
        long options = shaderc_compile_options_initialize();
        
        shaderc_compile_options_set_source_language(options, shaderc_source_language_glsl);
        shaderc_compile_options_set_target_env(options, shaderc_target_env_vulkan, shaderc_env_version_vulkan_1_2);
        shaderc_compile_options_set_optimization_level(options, shaderc_optimization_level_performance);
        
        // Use proper filename extension for the hint
        String fileName = resourcePath.substring(resourcePath.lastIndexOf('/') + 1);
        
        VulkanRTMod.LOGGER.info("Shader source prepared. Length: " + sourceCode.length());
        
        long result = shaderc_compile_into_spv(
            compiler, 
            sourceCode, 
            kind,           // ← The critical parameter!
            fileName,       // Hint with actual filename
            "main", 
            options
        );
        
        if (shaderc_result_get_compilation_status(result) != shaderc_compilation_status_success) {
            String error = shaderc_result_get_error_message(result);
            VulkanRTMod.LOGGER.error("--- FAILED SHADER SOURCE ---");
            VulkanRTMod.LOGGER.error(sourceCode);
            VulkanRTMod.LOGGER.error("----------------------------");
            VulkanRTMod.LOGGER.error("Compilation error: " + error);
            
            shaderc_result_release(result);
            shaderc_compile_options_release(options);
            shaderc_compiler_release(compiler);
            throw new RuntimeException("Shader compilation failed: " + error);
        }
        
        ByteBuffer blob = shaderc_result_get_bytes(result);
        if (blob == null) {
            shaderc_result_release(result);
            shaderc_compile_options_release(options);
            shaderc_compiler_release(compiler);
            throw new RuntimeException("Shader compilation returned null SPIR-V");
        }
        
        ByteBuffer output = ByteBuffer.allocateDirect(blob.remaining());
        output.put(blob);
        output.flip();
        
        VulkanRTMod.LOGGER.info("Shader compiled successfully. SPIR-V size: " + output.remaining() + " bytes");
        
        shaderc_result_release(result);
        shaderc_compile_options_release(options);
        shaderc_compiler_release(compiler);
        
        return output;
    }
    
    /**
     * Auto-detect shader kind from file extension
     */
    private static int detectShaderKind(String path) {
        String lower = path.toLowerCase();
        if (lower.endsWith(".vert")) return shaderc_vertex_shader;
        if (lower.endsWith(".frag")) return shaderc_fragment_shader;
        if (lower.endsWith(".comp")) return shaderc_compute_shader;
        if (lower.endsWith(".geom")) return shaderc_geometry_shader;
        if (lower.endsWith(".tesc")) return shaderc_tess_control_shader;
        if (lower.endsWith(".tese")) return shaderc_tess_evaluation_shader;
        if (lower.endsWith(".rgen")) return shaderc_raygen_shader;
        if (lower.endsWith(".rint")) return shaderc_intersection_shader;
        if (lower.endsWith(".rahit")) return shaderc_anyhit_shader;
        if (lower.endsWith(".rchit")) return shaderc_closesthit_shader;
        if (lower.endsWith(".rmiss")) return shaderc_miss_shader;
        if (lower.endsWith(".rcall")) return shaderc_callable_shader;
        
        throw new RuntimeException("Cannot detect shader kind from extension: " + path);
    }
    
    /**
     * Get human-readable shader kind name for logging
     */
    private static String getKindName(int kind) {
        if (kind == shaderc_vertex_shader) return "VERTEX";
        if (kind == shaderc_fragment_shader) return "FRAGMENT";
        if (kind == shaderc_compute_shader) return "COMPUTE";
        if (kind == shaderc_geometry_shader) return "GEOMETRY";
        if (kind == shaderc_tess_control_shader) return "TESS_CONTROL";
        if (kind == shaderc_tess_evaluation_shader) return "TESS_EVAL";
        if (kind == shaderc_raygen_shader) return "RAY_GEN";
        if (kind == shaderc_intersection_shader) return "RAY_INTERSECTION";
        if (kind == shaderc_anyhit_shader) return "RAY_ANY_HIT";
        if (kind == shaderc_closesthit_shader) return "RAY_CLOSEST_HIT";
        if (kind == shaderc_miss_shader) return "RAY_MISS";
        if (kind == shaderc_callable_shader) return "RAY_CALLABLE";
        return "UNKNOWN(" + kind + ")";
    }

    private static String readResource(String path) {
        InputStream is = ShaderCompiler.class.getClassLoader().getResourceAsStream(path);
        if (is == null) {
            is = ShaderCompiler.class.getResourceAsStream("/" + path);
        }
        
        if (is == null) {
            throw new RuntimeException("Shader resource not found: " + path);
        }

        try (InputStream stream = is) {
            return readStream(stream);
        } catch (IOException e) {
            throw new RuntimeException("Failed to read shader resource: " + path, e);
        }
    }

    private static String readStream(InputStream is) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        int nRead;
        byte[] data = new byte[1024];
        while ((nRead = is.read(data, 0, data.length)) != -1) {
            buffer.write(data, 0, nRead);
        }
        buffer.flush();
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }
}