// license:GPLv3+

#pragma once

#include <EGL/egl.h>
#include <GLES3/gl3.h>

#include "XRGraphicBackend.h"

class XROpenGLESBackend final : public XRGraphicBackend
{
public:
   XROpenGLESBackend(XrInstance instance, XrSystemId system)
   {
      PFN_xrGetOpenGLESGraphicsRequirementsKHR getRequirements = nullptr;
      XrGraphicsRequirementsOpenGLESKHR requirements { XR_TYPE_GRAPHICS_REQUIREMENTS_OPENGL_ES_KHR };
      if (XR_FAILED(xrGetInstanceProcAddr(instance, "xrGetOpenGLESGraphicsRequirementsKHR", reinterpret_cast<PFN_xrVoidFunction*>(&getRequirements)))
         || !getRequirements || XR_FAILED(getRequirements(instance, system, &requirements)))
      {
         PLOGE << "OpenXR OpenGL ES graphics requirements are unavailable";
         return;
      }

      m_display = eglGetDisplay(EGL_DEFAULT_DISPLAY);
      const EGLint configAttributes[] = { EGL_RENDERABLE_TYPE, EGL_OPENGL_ES3_BIT, EGL_SURFACE_TYPE, EGL_PBUFFER_BIT,
         EGL_RED_SIZE, 8, EGL_GREEN_SIZE, 8, EGL_BLUE_SIZE, 8, EGL_ALPHA_SIZE, 8, EGL_NONE };
      EGLConfig config {};
      EGLint count = 0;
      if (m_display == EGL_NO_DISPLAY || !eglInitialize(m_display, nullptr, nullptr)
         || !eglBindAPI(EGL_OPENGL_ES_API) || !eglChooseConfig(m_display, configAttributes, &config, 1, &count) || count == 0)
      {
         PLOGE << "Could not choose an EGL config for OpenXR: " << eglGetError();
         return;
      }

      const EGLint surfaceAttributes[] = { EGL_WIDTH, 16, EGL_HEIGHT, 16, EGL_NONE };
      const EGLint contextAttributes[] = { EGL_CONTEXT_CLIENT_VERSION, 3, EGL_NONE };
      m_surface = eglCreatePbufferSurface(m_display, config, surfaceAttributes);
      m_context = eglCreateContext(m_display, config, EGL_NO_CONTEXT, contextAttributes);
      if (m_surface == EGL_NO_SURFACE || m_context == EGL_NO_CONTEXT || !eglMakeCurrent(m_display, m_surface, m_surface, m_context))
      {
         PLOGE << "Could not make the OpenXR EGL context current: " << eglGetError();
         return;
      }

      GLint major = 0;
      GLint minor = 0;
      glGetIntegerv(GL_MAJOR_VERSION, &major);
      glGetIntegerv(GL_MINOR_VERSION, &minor);
      const XrVersion version = XR_MAKE_VERSION(major, minor, 0);
      if (version < requirements.minApiVersionSupported || version > requirements.maxApiVersionSupported)
      {
         PLOGE << "OpenGL ES " << major << '.' << minor << " is outside the OpenXR graphics requirements";
         return;
      }
      m_binding.display = m_display;
      m_binding.config = config;
      m_binding.context = m_context;
      eglMakeCurrent(m_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
      PLOGI << "Created OpenXR OpenGL ES " << major << '.' << minor << " context";
   }

   ~XROpenGLESBackend() override
   {
      if (m_context != EGL_NO_CONTEXT)
      {
         if (eglGetCurrentContext() == m_context)
            eglMakeCurrent(m_display, EGL_NO_SURFACE, EGL_NO_SURFACE, EGL_NO_CONTEXT);
         eglDestroyContext(m_display, m_context);
      }
      if (m_surface != EGL_NO_SURFACE)
         eglDestroySurface(m_display, m_surface);
   }

   void* GetGraphicContext() const override { return m_binding.context; }
   bool MakeGraphicContextCurrent() override { return eglMakeCurrent(m_display, m_surface, m_surface, m_context) == EGL_TRUE; }
   bgfx::RendererType::Enum GetRendererType() const override { return bgfx::RendererType::OpenGLES; }
   void* GetGraphicsBinding() override { return &m_binding; }

   XrSwapchainImageBaseHeader* AllocateSwapchainImageData(XrSwapchain swapchain, VRDevice::SwapchainType, uint32_t count) override
   {
      auto& images = m_images[swapchain];
      images.assign(count, { XR_TYPE_SWAPCHAIN_IMAGE_OPENGL_ES_KHR });
      return reinterpret_cast<XrSwapchainImageBaseHeader*>(images.data());
   }

   void FreeSwapchainImageData(XrSwapchain swapchain) override { m_images.erase(swapchain); }

   void* GetSwapchainImage(XrSwapchain swapchain, uint32_t index) override
   {
      return reinterpret_cast<void*>(static_cast<uintptr_t>(m_images.at(swapchain).at(index).image));
   }

   void CreateImageViews(VRDevice::SwapchainInfo& swapchain) override
   {
      PLOGI << "OpenGL ES swapchain format: 0x" << std::hex << swapchain.backendFormat << std::dec;
      uint64_t flags = BGFX_TEXTURE_RT | BGFX_TEXTURE_RT_WRITE_ONLY;
      switch (swapchain.backendFormat)
      {
      case GL_SRGB8_ALPHA8: flags |= BGFX_TEXTURE_SRGB; [[fallthrough]];
      case GL_RGBA8: swapchain.format = bgfx::TextureFormat::RGBA8; break;
      case GL_DEPTH24_STENCIL8: swapchain.format = bgfx::TextureFormat::D24S8; flags |= BGFX_TEXTURE_BLIT_DST; break;
      case GL_DEPTH_COMPONENT32F: swapchain.format = bgfx::TextureFormat::D32F; flags |= BGFX_TEXTURE_BLIT_DST; break;
      case GL_DEPTH_COMPONENT24: swapchain.format = bgfx::TextureFormat::D24; flags |= BGFX_TEXTURE_BLIT_DST; break;
      case GL_DEPTH_COMPONENT16: swapchain.format = bgfx::TextureFormat::D16; flags |= BGFX_TEXTURE_BLIT_DST; break;
      default: PLOGE << "Unsupported OpenGL ES swapchain format: " << swapchain.backendFormat; return;
      }
      for (const auto& image : m_images.at(swapchain.swapchain))
         swapchain.imageViews.push_back(bgfx::createTexture2D(static_cast<uint16_t>(swapchain.width),
            static_cast<uint16_t>(swapchain.height), false, static_cast<uint16_t>(swapchain.arraySize), swapchain.format,
            flags, nullptr, static_cast<uintptr_t>(image.image)));
   }

   int64_t SelectColorSwapchainFormat(const std::vector<int64_t>& formats) override
   {
      // Iterate our preference order so GL_SRGB8_ALPHA8 is chosen over GL_RGBA8 regardless of runtime list order
      for (const int64_t preferred : GetSupportedColorSwapchainFormats())
         if (std::ranges::find(formats, preferred) != formats.end())
            return preferred;
      return XRGraphicBackend::SelectColorSwapchainFormat(formats);
   }

   const std::vector<int64_t> GetSupportedColorSwapchainFormats() override { return { GL_SRGB8_ALPHA8, GL_RGBA8 }; }
   const std::vector<int64_t> GetSupportedDepthSwapchainFormats() override
   {
      return { GL_DEPTH24_STENCIL8, GL_DEPTH_COMPONENT32F, GL_DEPTH_COMPONENT24, GL_DEPTH_COMPONENT16 };
   }

private:
   EGLDisplay m_display = EGL_NO_DISPLAY;
   EGLSurface m_surface = EGL_NO_SURFACE;
   EGLContext m_context = EGL_NO_CONTEXT;
   XrGraphicsBindingOpenGLESAndroidKHR m_binding { XR_TYPE_GRAPHICS_BINDING_OPENGL_ES_ANDROID_KHR };
   std::unordered_map<XrSwapchain, std::vector<XrSwapchainImageOpenGLESKHR>> m_images;
};
