package com.vulkanrt.sys;

import org.lwjgl.util.shaderc.Shaderc;
import java.nio.ByteBuffer;
import static org.lwjgl.util.shaderc.Shaderc.*;

public class ShaderCompiler {
    
    public static ByteBuffer compileShader(String source, int kind) {
        long compiler = shaderc_compiler_initialize();
        long options = shaderc_compile_options_initialize();
        
        // shaderc_compile_into_spv(compiler, source, len, kind, filename, entry_point, options)
        long result = shaderc_compile_into_spv(compiler, source, kind, "shader.comp", "main", options);
        
        if (shaderc_result_get_compilation_status(result) != shaderc_compilation_status_success) {
            String error = shaderc_result_get_error_message(result);
            shaderc_result_release(result);
            shaderc_compiler_release(compiler);
            throw new RuntimeException("Shader compilation failed: " + error);
        }
        
        ByteBuffer blob = shaderc_result_get_bytes(result);
        // We must copy the data because 'result' will be released
        ByteBuffer output = ByteBuffer.allocateDirect(blob.remaining());
        output.put(blob);
        output.flip();
        
        shaderc_result_release(result);
        shaderc_compiler_release(compiler);
        
        return output;
    }
}