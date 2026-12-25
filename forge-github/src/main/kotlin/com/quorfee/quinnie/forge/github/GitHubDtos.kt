package com.quorfee.quinnie.forge.github

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
internal data class GitHubUserDto(
    val login: String,
    val name: String? = null,
)

@Serializable
internal data class GitHubRepoOwnerDto(
    val login: String,
)

@Serializable
internal data class GitHubRepoDto(
    val name: String,
    val owner: GitHubRepoOwnerDto,
    @SerialName("default_branch")
    val defaultBranch: String = "main",
)

@Serializable
internal data class GitHubLabelDto(
    val name: String,
)

@Serializable
internal data class GitHubIssueDto(
    val number: Int,
    val title: String,
    val body: String? = null,
    val state: String = "open",
    val user: GitHubUserDto? = null,
    val labels: List<GitHubLabelDto> = emptyList(),
    @SerialName("updated_at")
    val updatedAt: String? = null,
    @SerialName("pull_request")
    val pullRequest: JsonElement? = null,
)

@Serializable
internal data class GitHubBranchRefDto(
    val ref: String,
    val sha: String? = null,
)

@Serializable
internal data class GitHubPullRequestDto(
    val number: Int,
    val title: String,
    val body: String? = null,
    val state: String = "open",
    val draft: Boolean = false,
    @SerialName("merged_at")
    val mergedAt: String? = null,
    val user: GitHubUserDto? = null,
    val head: GitHubBranchRefDto,
    val base: GitHubBranchRefDto,
    @SerialName("updated_at")
    val updatedAt: String? = null,
)

@Serializable
internal data class GitHubPullFileDto(
    val filename: String,
    val status: String,
    val additions: Int = 0,
    val deletions: Int = 0,
    val patch: String? = null,
)

@Serializable
internal data class GitHubCommentDto(
    val id: Long,
    val body: String? = null,
    val user: GitHubUserDto? = null,
    @SerialName("created_at")
    val createdAt: String? = null,
    @SerialName("author_association")
    val authorAssociation: String? = null,
)

@Serializable
internal data class GitHubCreateCommentRequestDto(
    val body: String,
)

@Serializable
internal data class GitHubCheckRunsResponseDto(
    @SerialName("check_runs")
    val checkRuns: List<GitHubCheckRunDto> = emptyList(),
)

@Serializable
internal data class GitHubCheckRunDto(
    val id: Long,
    val name: String,
    val status: String,
    val conclusion: String? = null,
    @SerialName("html_url")
    val htmlUrl: String? = null,
)

@Serializable
internal data class GitHubCreateReviewRequestDto(
    val event: String,
    val body: String? = null,
)

@Serializable
internal data class GitHubContentEntryDto(
    val name: String,
    val path: String,
    val type: String,
    val content: String? = null,
    val encoding: String? = null,
)

@Serializable
internal data class GitHubErrorDto(
    val message: String? = null,
)
