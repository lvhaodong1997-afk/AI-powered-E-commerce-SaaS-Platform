<template>
  <main class="public-legal-page">
    <section class="legal-shell">
      <p class="eyebrow">ClipForge Studio</p>
      <h1>Privacy Policy</h1>
      <p class="updated">Last updated: December 25, 2026</p>

      <article>
        <p>In this policy, “we”, “us”, and “our” refer to ClipForge Studio.</p>
        <h2>1. Overview</h2>
        <p>
          ClipForge Studio is a web-based video creation and publishing tool for creators and
          businesses. This Privacy Policy explains how we collect, use, store, and protect
          information when users create edited videos and connect TikTok or YouTube for publishing.
        </p>

        <h2>2. Information We Collect</h2>
        <p>
          We collect account information needed to operate the service, including login identity,
          company workspace settings, uploaded media, generated video assets, captions, publishing
          settings, and operational logs. When a user connects TikTok, we store TikTok account
          identifiers, display information, authorization status, token status, and encrypted access
          tokens required to publish only on behalf of that authorized user.
        </p>

        <h2>3. TikTok Data and Permissions</h2>
        <p>
          We use TikTok OAuth so users can explicitly authorize access to their own TikTok account.
          Requested permissions may include user.info.basic, video.upload, and video.publish. We use
          user.info.basic to show the connected TikTok account, video.upload for upload-to-inbox
          flows, and video.publish for user-confirmed Direct Post publishing. We do not publish
          content automatically without user action.
        </p>

        <h2>4. TikTok Service Availability</h2>
        <p>
          TikTok-related features are intended only for users in regions where TikTok services and
          TikTok APIs are available. ClipForge Studio does not provide TikTok publishing
          functionality for mainland China-only use cases.
        </p>

        <h2>5. Google and YouTube Data</h2>
        <p>
          ClipForge Studio uses YouTube API Services when you choose to connect a YouTube channel
          through Google OAuth. The <code>youtube.readonly</code> permission is used to identify the
          authorized channel by its ID and name and to check the processing status of videos you
          submit through ClipForge Studio. The <code>youtube.upload</code> permission is used to
          upload the video you select to that channel. We send the video and its publishing
          settings, such as title, description, and visibility, to YouTube to carry out your request.
        </p>
        <p>
          With the channel owner's permission, we also use <code>youtube.readonly</code> to read
          video visibility, timestamps, metadata and basic counts, and <code>yt-analytics.readonly</code>
          for non-monetary performance reports. A connected publishing application can receive
          authorized reports, available comments and replies for its workspace. We do not access revenue data.
        </p>
        <p>
          Comment management in ClipForge Studio is optional. When you enable it,
          <code>youtube.force-ssl</code> lets us display comments, replies, author names, avatars and
          moderation status for your published videos. Only at your request, we send your comment or
          reply to YouTube, edit or delete your channel's own comments, or approve or reject comments
          on your videos. Rejecting a comment hides it and its replies. We do not store comment text
          or author profiles in the comment activity history. This history records the workspace user,
          local publishing record, action, time and outcome. You can continue using basic publishing
          without enabling comment management.
        </p>
        <p>
          We store the channel ID and name, connection status, and token expiry with the connected
          workspace. We encrypt access and refresh tokens at rest and use them to maintain the
          connection and carry out YouTube requests. We store publishing results, such as the
          YouTube video ID and processing status, so authorized workspace users or their connected
          publishing application can see the result. We do not sell Google user data.
        </p>
        <p>
          Disconnecting the channel in ClipForge Studio disables the local connection and clears the
          stored authorization tokens. To revoke access with Google, remove ClipForge Studio in your
          <a href="https://myaccount.google.com/permissions">Google Account permissions</a>.
          Disconnecting does not itself delete videos already uploaded to YouTube or erase
          publishing history. To request deletion of YouTube data we store, follow the
          <a href="/data-deletion">data deletion instructions</a> and identify the workspace and
          YouTube data you want removed. See the
          <a href="https://policies.google.com/privacy">Google Privacy Policy</a> for how Google
          handles data.
        </p>

        <h2>6. How We Use Information</h2>
        <p>
          Information is used to provide video analysis, script generation, video editing,
          publishing configuration, TikTok authorization, upload processing, publishing status
          tracking, customer support, fraud prevention, security monitoring, and service
          improvement.
        </p>

        <h2>7. User Control</h2>
        <p>
          Users can choose whether to connect TikTok, select the video to publish, review the
          caption and privacy settings, and confirm each publish action. Users may revoke TikTok
          access from TikTok account settings or request token removal from ClipForge Studio
          support.
        </p>

        <h2>8. Data Sharing</h2>
        <p>
          We do not sell personal information. We share data only with service providers needed to
          operate the product, such as infrastructure, storage, analytics, AI processing, and TikTok
          APIs when the user chooses to publish or upload content.
        </p>

        <h2>9. Security</h2>
        <p>
          TikTok tokens are encrypted at rest. Access to backend systems is limited to authorized
          operators. We use HTTPS, access control, logging, and operational monitoring to protect
          user information.
        </p>

        <h2>10. Retention and Deletion</h2>
        <p>
          We retain account, project, media, generated output, and publishing records while needed
          to provide the service, meet legal obligations, and support audit history. Users may
          request data deletion for account data, uploaded media assets, generated videos, or TikTok
          authorization records.
        </p>

        <h2>11. Contact</h2>
        <p>
          For privacy requests, account deletion, TikTok authorization removal, or security
          questions, contact ClipForge Studio support at
          <a href="mailto:shangan@zswo.net">shangan@zswo.net</a>.
        </p>
      </article>
    </section>
  </main>
</template>

<script setup lang="ts">
defineOptions({ name: 'PrivacyPolicy' })
</script>

<style scoped>
.public-legal-page {
  min-height: 100vh;
  padding: 48px 20px;
  background: #f6f7fb;
  color: #172033;
}

.legal-shell {
  max-width: 920px;
  margin: 0 auto;
  padding: 44px;
  background: #fff;
  border: 1px solid #e3e7ef;
  border-radius: 8px;
}

.eyebrow {
  margin: 0 0 10px;
  color: #4661a6;
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 0.08em;
  text-transform: uppercase;
}

h1 {
  margin: 0;
  font-size: 36px;
  line-height: 1.2;
}

.updated {
  margin: 12px 0 34px;
  color: #6d7482;
}

h2 {
  margin: 28px 0 10px;
  font-size: 20px;
}

p {
  margin: 0;
  color: #364052;
  font-size: 15px;
  line-height: 1.75;
}

a {
  color: #2454a6;
  font-weight: 700;
}

@media (max-width: 640px) {
  .public-legal-page {
    padding: 20px 12px;
  }

  .legal-shell {
    padding: 28px 20px;
  }

  h1 {
    font-size: 30px;
  }
}
</style>
