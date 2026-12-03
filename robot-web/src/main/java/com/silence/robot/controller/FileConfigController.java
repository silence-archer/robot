package com.silence.robot.controller;

import com.silence.robot.domain.FileConfigDto;
import com.silence.robot.dto.DataResponse;
import com.silence.robot.service.FileConfigService;
import org.springframework.web.bind.annotation.*;

import jakarta.annotation.Resource;
import java.util.List;

/**
 * 文件配置处理
 *
 * @author silence
 * @since 2021/2/5
 */
@RestController
public class FileConfigController {
    @Resource
    private FileConfigService fileConfigService;

    @PostMapping("/addLogConfig")
    public DataResponse<?> addFileConfig(@RequestBody FileConfigDto fileConfigDto) {
        fileConfigService.addFileConfig(fileConfigDto);
        return new DataResponse<>();
    }

    @PostMapping("/updateLogConfig")
    public DataResponse<?> updateFileConfig(@RequestBody FileConfigDto fileConfigDto){
        fileConfigService.updateFileConfig(fileConfigDto);
        return new DataResponse<>();
    }

    @GetMapping("/deleteLogConfig")
    public DataResponse<?> deleteFileConfig(@RequestParam String id) {
        fileConfigService.deleteFileConfig(id);
        return new DataResponse<>();
    }

    @GetMapping("getLogConfigInfo")
    public DataResponse<List<FileConfigDto>> getLogConfigInfo(@RequestParam Integer page, @RequestParam Integer limit) {
        List<FileConfigDto> fileConfigDtos = fileConfigService.queryAllFileConfig();
        return new DataResponse<>(fileConfigDtos);
    }

    @GetMapping("/getLogConfigInfoByCondition")
    public DataResponse<FileConfigDto> getLogConfigInfoByCondition(@RequestParam String id) {
        FileConfigDto fileConfigDto = fileConfigService.queryFileConfigById(id);
        return new DataResponse<>(fileConfigDto);
    }
}
