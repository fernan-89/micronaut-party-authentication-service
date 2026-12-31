package com.thinklab.domain.exception;

import com.thinklab.kit.domain.BusinessException;

import java.util.UUID;

/** The access key does not exist for the caller: nobody has it, or it is of another person or organisation. HTTP 404. */
public class AccessKeyNotFoundException extends BusinessException {

    private static final String ERROR_CODE = "ERR-USR-00404";

    public AccessKeyNotFoundException(UUID id) {
        super(ERROR_CODE, String.format("Access key [%s] could not be found.", id));
    }
}
