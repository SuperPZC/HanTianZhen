#include "lsfg.cpp"
#include "engine40.hpp"
#include "extract/trans.hpp"
#include <android/hardware_buffer.h>
#include <jni.h>
#include <EGL/egl.h>
#include <EGL/eglext.h>
#include <GLES3/gl3.h>
#include <GLES2/gl2ext.h>
#include <array>
#include <cstring>
#include <stdexcept>
#include <thread>
#include <mutex>


#include <cmath>
#include <memory>

// Single Vulkan backend, owned by the current EGL thread. No Windows entry
// point is loaded. Only verified compute programs cross JNI.
namespace {
using Code=std::vector<uint8_t>;
using Programs=flow40::Programs;
std::mutex gate;
std::shared_ptr<Programs> translated,translated4;
std::unique_ptr<flow40::Engine> graph;
std::vector<Core::Image> imported;
std::thread::id owner;
int contextId=-1;
EGLDisplay egl=EGL_NO_DISPLAY;
// Two sources followed by 3.1 phases or three rotating 4.0 outputs.
constexpr int maxImages=5;
GLuint tex[maxImages]{};
AHardwareBuffer* buffers[maxImages]{};
EGLImageKHR images[maxImages]{};
PFNEGLDESTROYIMAGEKHRPROC destroyImage=nullptr;
const std::unordered_map<std::string,int> ids={
    {"mipmaps",255},{"generate",256},
    {"alpha[0]",267},{"alpha[1]",268},{"alpha[2]",269},{"alpha[3]",270},
    {"beta[0]",275},{"beta[1]",276},{"beta[2]",277},{"beta[3]",278},{"beta[4]",279},
    {"gamma[0]",257},{"gamma[1]",259},{"gamma[2]",260},{"gamma[3]",261},{"gamma[4]",262},
    {"delta[0]",257},{"delta[1]",263},{"delta[2]",264},{"delta[3]",265},{"delta[4]",266},
    {"delta[5]",258},{"delta[6]",271},{"delta[7]",272},{"delta[8]",273},{"delta[9]",274}
};
void require(bool ok,const char* what){
    if(!ok)throw std::runtime_error(what);
}
void report(JNIEnv* env,const char* why){
    if(!env->ExceptionCheck())env->ThrowNew(env->FindClass("java/lang/IllegalStateException"),why);
}
void checkOwner(){
    require(owner==std::this_thread::get_id() && contextId>=0,"no current LSFG session");
}
void waitGpu(){
    require(device && vkDeviceWaitIdle(device->device.handle())==VK_SUCCESS,"LSFG Vulkan wait failed");
}
void clearSession(){
    // Also unwind instance-only failures, which upstream finalize() skips.
    if(device)vkDeviceWaitIdle(device->device.handle());
    graph.reset();imported.clear();
    contexts.clear();
    device.reset();
    instance.reset();
    contextId=-1;
    glDeleteTextures(maxImages,tex);
    for(int i=0;i<maxImages;i++){
        if(images[i] && destroyImage)destroyImage(egl,images[i]);
        if(buffers[i])AHardwareBuffer_release(buffers[i]);
        images[i]=nullptr; buffers[i]=nullptr; tex[i]=0;
    }
    egl=EGL_NO_DISPLAY;
    owner={};
}
void allocate(uint32_t w,uint32_t h,int count){
    egl=eglGetCurrentDisplay();
    auto client=reinterpret_cast<PFNEGLGETNATIVECLIENTBUFFERANDROIDPROC>(eglGetProcAddress("eglGetNativeClientBufferANDROID"));
    auto create=reinterpret_cast<PFNEGLCREATEIMAGEKHRPROC>(eglGetProcAddress("eglCreateImageKHR"));
    destroyImage=reinterpret_cast<PFNEGLDESTROYIMAGEKHRPROC>(eglGetProcAddress("eglDestroyImageKHR"));
    auto bind=reinterpret_cast<PFNGLEGLIMAGETARGETTEXTURE2DOESPROC>(eglGetProcAddress("glEGLImageTargetTexture2DOES"));
    require(egl && client && create && destroyImage && bind,"EGL image interop unavailable");
    AHardwareBuffer_Desc desc{};
    desc.width=w;desc.height=h;desc.layers=1;
    desc.format=AHARDWAREBUFFER_FORMAT_R8G8B8A8_UNORM;
    desc.usage=AHARDWAREBUFFER_USAGE_GPU_SAMPLED_IMAGE|AHARDWAREBUFFER_USAGE_GPU_COLOR_OUTPUT;
    require(AHardwareBuffer_isSupported(&desc),"RGBA8 shared buffers unsupported");
    glActiveTexture(GL_TEXTURE0);
    glGenTextures(count,tex);
    for(int i=0;i<count;i++){
        require(AHardwareBuffer_allocate(&desc,&buffers[i])==0,"AHB allocation failed");
        const EGLint attrs[]={EGL_IMAGE_PRESERVED_KHR,EGL_TRUE,EGL_NONE};
        images[i]=create(egl,EGL_NO_CONTEXT,EGL_NATIVE_BUFFER_ANDROID,client(buffers[i]),attrs);
        require(images[i]!=EGL_NO_IMAGE_KHR,"EGL image import failed");
        glBindTexture(GL_TEXTURE_2D,tex[i]);
        bind(GL_TEXTURE_2D,images[i]);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MIN_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_MAG_FILTER,GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_S,GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_WRAP_T,GL_CLAMP_TO_EDGE);
        require(glGetError()==GL_NO_ERROR,"AHB texture setup failed");
    }
}
void checkDevice(){
    VkPhysicalDevice p=device->device.getPhysicalDevice();
    VkPhysicalDeviceProperties props{};
    vkGetPhysicalDeviceProperties(p,&props);
    require(props.apiVersion>=VK_API_VERSION_1_3,"Vulkan 1.3 required by DXBC translator");
    VkPhysicalDeviceVulkan12Features f12{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_VULKAN_1_2_FEATURES};
    VkPhysicalDeviceFeatures2 f{VK_STRUCTURE_TYPE_PHYSICAL_DEVICE_FEATURES_2,&f12};
    vkGetPhysicalDeviceFeatures2(p,&f);
    require(f12.vulkanMemoryModel,"VulkanMemoryModel unavailable");
    VkFormatProperties fmt{};
    vkGetPhysicalDeviceFormatProperties(p,VK_FORMAT_R8G8B8A8_UNORM,&fmt);
    constexpr auto required=VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT|VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT;
    require((fmt.optimalTilingFeatures & required)==required,"RGBA8 storage unavailable");
}
void submit(int slot){if(graph)graph->submit(slot);else LSFG_3_1::presentContext(contextId,-1,{});}
}
#define JNI_FN(name) extern "C" JNIEXPORT void JNICALL Java_cn_filmflow_lab_LsfgBridge_##name
JNI_FN(translate)(JNIEnv* env,jclass,jobjectArray inputs){
    std::lock_guard lock(gate);
    try{
        int n=inputs?env->GetArrayLength(inputs):0;
        require(n==25 || n==32,"incorrect program count");
        // Java checks each SHA-256 on every import / playback. All accepted
        // sessions therefore have the same program set.
        auto& cache=n==32?translated4:translated;
        if(cache)return;
        auto table=std::make_shared<Programs>(n);
        for(int i=0;i<n;i++){
            auto blob=static_cast<jbyteArray>(env->GetObjectArrayElement(inputs,i));
            require(blob!=nullptr,"missing program");
            jsize size=env->GetArrayLength(blob);
            require(size>=32 && size<=1048576,"invalid DXBC length");
            Code code(size);
            env->GetByteArrayRegion(blob,0,size,reinterpret_cast<jbyte*>(code.data()));
            env->DeleteLocalRef(blob);
            if(env->ExceptionCheck())return;
            try{
                auto spv=Extract::translateShader(std::move(code));
                require(spv.size()>20 && !(spv.size()%4) && !memcmp(spv.data(),"\x03\x02\x23\x07",4),"bad SPIR-V");
                table->at(i)=std::move(spv);
            }catch(...){throw std::runtime_error("DXBC translation failed at "+std::to_string((n==32?401:255)+i));}
        }
        cache=std::move(table);
    }catch(const std::exception& ex){report(env,ex.what());}
    catch(...){report(env,"shader translation failed");}
}
JNI_FN(openNative)(JNIEnv* env,jclass,jint w,jint h,jfloat scale,jintArray result,jboolean four){
    std::lock_guard lock(gate);
    if(owner!=std::thread::id{}){report(env,"another LSFG session active");return;}
    owner=std::this_thread::get_id();
    try{
        require((four?translated4:translated) && w>=256 && h>=256 && scale>=.5f && scale<=1.f,"invalid LSFG configuration");
        const int count=result?env->GetArrayLength(result):0;
        require(four ? count==5 : (count==3 || count==4),"invalid LSFG output count");
        allocate(w,h,count);
        require(volkInitialize()==VK_SUCCESS,"Vulkan loader unavailable");
        LSFG_3_1::initialize(0x1463ABAC,false,1.f/scale,four?1:count-2,[table=translated](const std::string& name){
            require(bool(table),"3.1 program cache missing");
            return table->at(ids.at(name)-255);
        });
        checkDevice();
        if(four){
            auto& vk=device->device;
            flow40::Image shared[5]{};
            for(int i=0;i<count;i++){
                auto& image=imported.emplace_back(vk,VkExtent2D{uint32_t(w),uint32_t(h)},
                    VK_FORMAT_R8G8B8A8_UNORM,VK_IMAGE_USAGE_STORAGE_BIT|VK_IMAGE_USAGE_SAMPLED_BIT,
                    VK_IMAGE_ASPECT_COLOR_BIT,buffers[i]);
                shared[i]={image.handle(),image.getView()};
            }
            graph=std::make_unique<flow40::Engine>();
            graph->init(vk.handle(),vk.getPhysicalDevice(),vk.getComputeQueue(),vk.getComputeFamilyIdx(),
                        w,h,scale,*translated4,shared,true,vk.supportsNullDescriptor());
            contextId=0;
        }else{
            const std::vector<AHardwareBuffer*> outputs(buffers+2,buffers+count);
            contextId=LSFG_3_1::createContextFromAHB(buffers[0],buffers[1],outputs,
                {uint32_t(w),uint32_t(h)},VK_FORMAT_R8G8B8A8_UNORM);
        }
        jint out[maxImages]{};
        for(int i=0;i<count;i++)out[i]=jint(tex[i]);
        env->SetIntArrayRegion(result,0,count,out);
    }catch(const std::exception& ex){clearSession();report(env,ex.what());}
    catch(...){clearSession();report(env,"LSFG initialization failed");}
}
JNI_FN(dispatch)(JNIEnv* env,jclass,jboolean prime,jint slot){
    std::lock_guard lock(gate);
    try{
        checkOwner();
        // On a cut both
        // input slots hold A. Prime twice before submitting the first B.
        if(prime){submit(slot);waitGpu();}
        submit(slot);
    }catch(const std::exception& ex){report(env,ex.what());}
    catch(...){report(env,"LSFG submission failed");}
}
JNI_FN(syncNative)(JNIEnv* env,jclass){
    std::lock_guard lock(gate);
    try{checkOwner();waitGpu();}
    catch(const std::exception& ex){report(env,ex.what());}
    catch(...){report(env,"LSFG wait failed");}
}
JNI_FN(closeNative)(JNIEnv*,jclass){
    std::lock_guard lock(gate);
    if(owner==std::this_thread::get_id())clearSession();
}
