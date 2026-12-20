package me.rerere.rikkahub.data.skills

/**
 * 安装或保存技能前校验 SKILL.md。
 *
 * 技能目录名直接取 frontmatter 的 name，之后读取、编辑、删除都靠两者一致来定位目录，
 * 所以 name 必须能原样当作目录名，并且 [SkillManager] 能把这个技能列出来。
 */
object SkillValidator {
    const val MAX_NAME_LENGTH = 64
    const val MAX_DESCRIPTION_LENGTH = 1024
    const val MAX_LICENSE_LENGTH = 256
    const val MAX_COMPATIBILITY_LENGTH = 256
    const val MAX_CATEGORY_LENGTH = 64
    const val MAX_TAGS = 64
    const val MAX_TAG_LENGTH = 64
    const val MAX_METADATA_DEPTH = 8
    const val MAX_METADATA_NODES = 512
    const val MAX_METADATA_BYTES = 64 * 1024

    /** 通过时返回技能名，失败时为 [SkillValidationException] */
    fun validate(content: String): Result<String> = runCatching {
        val validation = SkillDocumentValidator.inspect(content)
        validation.legacyError?.let { throw SkillValidationException(it) }
        validation.name ?: throw SkillValidationException(SkillValidationError.MissingName)
    }
}

enum class SkillValidationError {
    MissingName,
    NameHasSurroundingWhitespace,
    NameTooLong,
    NameStartsWithDot,
    NameHasInvalidChars,
    MissingDescription,
}

/** 界面按 [error] 显示本地化文案 */
class SkillValidationException(val error: SkillValidationError) : IllegalArgumentException(error.name)
