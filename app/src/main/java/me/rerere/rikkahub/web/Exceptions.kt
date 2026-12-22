package me.rerere.rikkahub.web

sealed class ApiException(
    override val message: String
) : RuntimeException(message)

class BadRequestException(message: String) : ApiException(message)
class NotFoundException(message: String) : ApiException(message)
