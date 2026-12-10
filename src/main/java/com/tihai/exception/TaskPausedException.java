package com.tihai.exception;

/**
 * @Description : 用户手动暂停课程时抛出，用于终止当前刷课线程并让出线程池
 **/
public class TaskPausedException extends RuntimeException {

    public TaskPausedException(String message) {
        super(message);
    }
}
