#pragma once
#include "graph40.hpp"
#include <volk.h>
#include <algorithm>
#include <cstring>
#include <iterator>
#include <stdexcept>
#include <string>
#include <vector>

namespace flow40 {
using Programs=std::vector<std::vector<uint8_t>>;
struct Image { VkImage image{}; VkImageView view{}; VkDeviceMemory memory{}; };
inline void ok(VkResult r,const char* op){
    if(r!=VK_SUCCESS)throw std::runtime_error(std::string(op)+" VkResult="+std::to_string(r));
}
constexpr VkImageSubresourceRange color={VK_IMAGE_ASPECT_COLOR_BIT,0,1,0,1};
constexpr VkAccessFlags rw=VK_ACCESS_SHADER_READ_BIT|VK_ACCESS_SHADER_WRITE_BIT;
constexpr auto compute=VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT;
inline void barrier(VkCommandBuffer cmd,VkPipelineStageFlags src,VkAccessFlags before,
                    VkPipelineStageFlags dst,VkAccessFlags after){
    VkMemoryBarrier b{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
    b.srcAccessMask=before;b.dstAccessMask=after;
    vkCmdPipelineBarrier(cmd,src,dst,0,1,&b,0,nullptr,0,nullptr);
}

// One session, pre-recorded history, motion and output passes. The caller waits for completion
// before changing input slots or consuming the result. No allocations in submit.
class Engine {
    VkDevice dev{};
    VkPhysicalDevice gpu{};
    VkQueue queue{};
    uint32_t family{},width{},height{},sw{},sh{},parity{};
    bool external{},nulls{};
    VkPhysicalDeviceMemoryProperties memory{};
    VkDescriptorPool descriptors{};
    VkCommandPool pool{};
    VkCommandBuffer commands[11]{};
    VkSampler samplers[2]{};
    VkBuffer constants{};
    VkDeviceMemory uniformMemory{};
    struct Pipeline {
        VkDescriptorSetLayout set{};
        VkPipelineLayout layout{};
        VkPipeline pipe{};
        VkDescriptorType types[18]{};
        uint32_t count{};
    } pipelines[32]{};
    Image images[std::size(resources9)+1]{},sink{},io[5]{};

    VkDeviceMemory allocate(VkMemoryRequirements req,VkMemoryPropertyFlags flags){
        for(uint32_t i=0;i<memory.memoryTypeCount;i++){
            if(!(req.memoryTypeBits&(1u<<i)) || (memory.memoryTypes[i].propertyFlags&flags)!=flags)continue;
            VkMemoryAllocateInfo info{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
            info.allocationSize=req.size;info.memoryTypeIndex=i;
            VkDeviceMemory result{};
            ok(vkAllocateMemory(dev,&info,nullptr,&result),"allocate");
            return result;
        }
        throw std::runtime_error("no compatible Vulkan memory");
    }
    static VkFormat format(uint8_t id){
        switch(id){
        case 28:return VK_FORMAT_R8G8B8A8_UNORM;
        case 34:return VK_FORMAT_R16G16_SFLOAT;
        case 54:return VK_FORMAT_R16_SFLOAT;
        case 61:return VK_FORMAT_R8_UNORM;
        default:throw std::runtime_error("unsupported graph format");
        }
    }
    static uint32_t divUp(uint32_t v,int n){return (v+(1u<<n)-1)>>n;}
    void makeImage(Image& im,uint32_t w,uint32_t h,VkFormat fmt){
        VkImageCreateInfo ci{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        ci.imageType=VK_IMAGE_TYPE_2D;ci.format=fmt;ci.extent={w,h,1};
        ci.mipLevels=ci.arrayLayers=1;ci.samples=VK_SAMPLE_COUNT_1_BIT;
        ci.usage=VK_IMAGE_USAGE_TRANSFER_DST_BIT|VK_IMAGE_USAGE_SAMPLED_BIT|VK_IMAGE_USAGE_STORAGE_BIT;
        ok(vkCreateImage(dev,&ci,nullptr,&im.image),"image");
        VkMemoryRequirements req{};
        vkGetImageMemoryRequirements(dev,im.image,&req);
        im.memory=allocate(req,VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        ok(vkBindImageMemory(dev,im.image,im.memory,0),"bind image");
        VkImageViewCreateInfo vi{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        vi.image=im.image;vi.viewType=VK_IMAGE_VIEW_TYPE_2D;vi.format=fmt;vi.subresourceRange=color;
        ok(vkCreateImageView(dev,&vi,nullptr,&im.view),"image view");
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.image=im.image;b.subresourceRange=color;b.newLayout=VK_IMAGE_LAYOUT_GENERAL;
        b.srcQueueFamilyIndex=b.dstQueueFamilyIndex=VK_QUEUE_FAMILY_IGNORED;
        b.dstAccessMask=VK_ACCESS_TRANSFER_WRITE_BIT;
        auto cmd=commands[2];
        vkCmdPipelineBarrier(cmd,VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,VK_PIPELINE_STAGE_TRANSFER_BIT,0,
                             0,nullptr,0,nullptr,1,&b);
        VkClearColorValue black{};
        vkCmdClearColorImage(cmd,im.image,VK_IMAGE_LAYOUT_GENERAL,&black,1,&color);
    }
    void uniforms(float scale){
        struct Params { uint32_t offsetX,offsetY,alpha,hdr; float ratio,phase,pad[2]; };
        // The full input is already cropped. I is a pixel offset, not the texture size.
        Params data{0,0,0,0,1.f/scale,.5f,{}};
        static_assert(sizeof(data)==32);
        VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        info.size=sizeof(data);info.usage=VK_BUFFER_USAGE_UNIFORM_BUFFER_BIT;
        ok(vkCreateBuffer(dev,&info,nullptr,&constants),"constants");
        VkMemoryRequirements req{};
        vkGetBufferMemoryRequirements(dev,constants,&req);
        uniformMemory=allocate(req,VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT|VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        ok(vkBindBufferMemory(dev,constants,uniformMemory,0),"bind constants");
        void* mapped{};
        ok(vkMapMemory(dev,uniformMemory,0,sizeof(data),0,&mapped),"map constants");
        std::memcpy(mapped,&data,sizeof(data));vkUnmapMemory(dev,uniformMemory);
        for(int i=0;i<2;i++){
            VkSamplerCreateInfo s{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
            s.magFilter=s.minFilter=VK_FILTER_LINEAR;s.mipmapMode=VK_SAMPLER_MIPMAP_MODE_LINEAR;
            s.addressModeU=s.addressModeV=s.addressModeW=i?VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE:VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
            ok(vkCreateSampler(dev,&s,nullptr,&samplers[i]),"sampler");
        }
    }
    void pipeline(int i,const Programs& code){
        auto& p=pipelines[i];
        if(p.pipe)return;
        auto k=kernels[i];
        VkDescriptorSetLayoutBinding bindings[18]{};
        auto add=[&](int count,VkDescriptorType type){
            while(count--){
                p.types[p.count]=type;
                bindings[p.count]={p.count,type,1,VK_SHADER_STAGE_COMPUTE_BIT,nullptr};
                p.count++;
            }
        };
        add(k.cb,VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER);
        add(k.samplers,VK_DESCRIPTOR_TYPE_SAMPLER);
        add(k.inputs,VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE);
        add(k.outputs,VK_DESCRIPTOR_TYPE_STORAGE_IMAGE);
        VkDescriptorSetLayoutCreateInfo set{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
        set.bindingCount=p.count;set.pBindings=bindings;
        ok(vkCreateDescriptorSetLayout(dev,&set,nullptr,&p.set),"set layout");
        VkPipelineLayoutCreateInfo layout{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
        layout.setLayoutCount=1;layout.pSetLayouts=&p.set;
        ok(vkCreatePipelineLayout(dev,&layout,nullptr,&p.layout),"pipeline layout");
        VkShaderModuleCreateInfo module{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        module.codeSize=code.at(i).size();module.pCode=reinterpret_cast<const uint32_t*>(code[i].data());
        VkShaderModule shader{};
        ok(vkCreateShaderModule(dev,&module,nullptr,&shader),"shader");
        VkComputePipelineCreateInfo ci{VK_STRUCTURE_TYPE_COMPUTE_PIPELINE_CREATE_INFO};
        ci.layout=p.layout;ci.stage.sType=VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO;
        ci.stage.stage=VK_SHADER_STAGE_COMPUTE_BIT;ci.stage.module=shader;ci.stage.pName="main";
        auto r=vkCreateComputePipelines(dev,VK_NULL_HANDLE,1,&ci,nullptr,&p.pipe);
        vkDestroyShaderModule(dev,shader,nullptr);
        if(r!=VK_SUCCESS)throw std::runtime_error("pipeline "+std::to_string(401+i)+" VkResult="+std::to_string(r));
    }
    void bind(VkCommandBuffer cmd,const Step& s,int frame,const uint8_t* alt,int output){
        auto& p=pipelines[s.id-401];
        auto k=kernels[s.id-401];
        VkDescriptorSetAllocateInfo ai{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        ai.descriptorPool=descriptors;ai.descriptorSetCount=1;ai.pSetLayouts=&p.set;
        VkDescriptorSet set{};
        ok(vkAllocateDescriptorSets(dev,&ai,&set),"descriptor set");
        VkDescriptorImageInfo views[18]{};
        VkDescriptorBufferInfo cb{constants,0,32};
        VkWriteDescriptorSet writes[18]{};
        for(uint32_t b=0;b<p.count;b++){
            auto& w=writes[b];w.sType=VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET;
            w.dstSet=set;w.dstBinding=b;w.descriptorType=p.types[b];w.descriptorCount=1;
            if(b<k.cb){w.pBufferInfo=&cb;continue;}
            w.pImageInfo=&views[b];
            int j=int(b)-k.cb;
            if(j<k.samplers){views[b].sampler=samplers[k.firstSampler+j];continue;}
            j-=k.samplers;
            int ref=s.refs[j];
            VkImageView view{};
            if(ref==555)view=io[frame].view;
            else if(ref==3 || ref==4)view=io[output].view;
            else if(!ref && j>=k.inputs)view=sink.view;
            else view=images[frame?alt[ref]:ref].view;
            views[b].imageView=view;views[b].imageLayout=VK_IMAGE_LAYOUT_GENERAL;
        }
        vkUpdateDescriptorSets(dev,p.count,writes,0,nullptr);
        vkCmdBindPipeline(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,p.pipe);
        vkCmdBindDescriptorSets(cmd,VK_PIPELINE_BIND_POINT_COMPUTE,p.layout,0,1,&set,0,nullptr);
        bool full=s.id==401 || s.id==403 || s.id==404;
        vkCmdDispatch(cmd,divUp(full?width:sw,s.dx),divUp(full?height:sh,s.dy),1);
    }
    // Only transfer ownership of the buffer touched by this pass. Other
    // output slots can still be sampled by the EGL presenter.
    void ownership(VkCommandBuffer cmd,int index,bool acquire){
        if(!external)return;
        VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
        b.oldLayout=b.newLayout=VK_IMAGE_LAYOUT_GENERAL;
        b.image=io[index].image;b.subresourceRange=color;
        b.srcQueueFamilyIndex=acquire?VK_QUEUE_FAMILY_EXTERNAL:family;
        b.dstQueueFamilyIndex=acquire?family:VK_QUEUE_FAMILY_EXTERNAL;
        (acquire?b.dstAccessMask:b.srcAccessMask)=index>=2?VK_ACCESS_SHADER_WRITE_BIT:VK_ACCESS_SHADER_READ_BIT;
        vkCmdPipelineBarrier(cmd,acquire?VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT:compute,
            acquire?compute:VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT,0,0,nullptr,0,nullptr,1,&b);
    }
    void run(const VkCommandBuffer* batch,uint32_t count){
        VkSubmitInfo submit{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        submit.commandBufferCount=count;submit.pCommandBuffers=batch;
        ok(vkQueueSubmit(queue,1,&submit,VK_NULL_HANDLE),"submit");
    }
    template<size_t N,size_t M>
    void record(const Resource (&resources)[N],const Step (&steps)[M],const uint8_t (&alt)[N+1],const Programs& code){
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        ok(vkBeginCommandBuffer(commands[2],&begin),"begin clear");
        if(!nulls){
            makeImage(images[0],1,1,VK_FORMAT_R8G8B8A8_UNORM);
            makeImage(sink,1,1,VK_FORMAT_R8G8B8A8_UNORM);
        }
        for(size_t i=1;i<=N;i++){
            if(i==3 || i==4)continue;
            auto r=resources[i-1];
            makeImage(images[i],r.level==255?width:divUp(sw,r.level),
                     r.level==255?height:divUp(sh,r.level),format(r.dxgi));
        }
        barrier(commands[2],VK_PIPELINE_STAGE_TRANSFER_BIT,VK_ACCESS_TRANSFER_WRITE_BIT,compute,rw);
        ok(vkEndCommandBuffer(commands[2]),"end clear");
        run(&commands[2],1);ok(vkQueueWaitIdle(queue),"clear");
        // Kernel 431 finishes the current frame features. A cut needs only
        // this prefix. Kernel 404 alone writes the selected shared output.
        size_t firstPair=0;
        while(firstPair<M && steps[firstPair].id!=405)firstPair++;
        if(!firstPair || firstPair>=M-1 || steps[firstPair-1].id!=431 || steps[M-1].id!=404)
            throw std::runtime_error("invalid LSFG40 pass boundaries");
        for(int i=0;i<2;i++){
            auto pass=[&](VkCommandBuffer cmd,size_t first,size_t last,int buffer){
                ok(vkBeginCommandBuffer(cmd,&begin),"begin");
                if(buffer>=0)ownership(cmd,buffer,true);
                for(size_t j=first;j<last;j++){
                    const auto& s=steps[j];
                    pipeline(s.id-401,code);
                    barrier(cmd,compute,rw,compute,rw);
                    bind(cmd,s,i,alt,buffer);
                }
                if(buffer>=0)ownership(cmd,buffer,false);
                ok(vkEndCommandBuffer(cmd),"end");
            };
            pass(commands[i],0,firstPair,i);
            pass(commands[3+i],firstPair,M-1,-1);
            for(int slot=0;slot<3;slot++)
                pass(commands[5+3*i+slot],M-1,M,2+slot);
        }
    }
public:
    Engine()=default;
    Engine(const Engine&)=delete;
    Engine& operator=(const Engine&)=delete;
    void init(VkDevice device,VkPhysicalDevice physical,VkQueue q,uint32_t index,uint32_t w,uint32_t h,
              float scale,const Programs& code,const Image (&shared)[5],bool imported,bool nullDescriptor){
        dev=device;gpu=physical;queue=q;family=index;external=imported;nulls=nullDescriptor;
        width=w;height=h;sw=uint32_t(w*scale);sh=uint32_t(h*scale);
        auto edge=std::min(sw,sh);
        if(edge<=256 || edge>2048 || (scale!=.75f && scale!=.6f && scale!=.5f) || code.size()!=32)
            throw std::runtime_error("unsupported LSFG40 dimensions or model");
        std::copy_n(shared,5,io);
        VkPhysicalDeviceProperties props{};vkGetPhysicalDeviceProperties(gpu,&props);
        VkPhysicalDeviceFeatures features{};vkGetPhysicalDeviceFeatures(gpu,&features);
        auto& limits=props.limits;
        if(limits.maxComputeWorkGroupInvocations<1024 || limits.maxComputeWorkGroupSize[0]<32 ||
           limits.maxComputeWorkGroupSize[1]<32 || limits.maxPerStageDescriptorStorageImages<8 ||
           limits.maxPerStageDescriptorSampledImages<13 || !features.shaderStorageImageWriteWithoutFormat)
            throw std::runtime_error("LSFG40 requires 32x32 groups, 8 storage and 13 sampled images");
        for(int id:{28,34,54,61}){
            VkFormatProperties f{};vkGetPhysicalDeviceFormatProperties(gpu,format(id),&f);
            constexpr auto need=VK_FORMAT_FEATURE_SAMPLED_IMAGE_FILTER_LINEAR_BIT|VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT|
                VK_FORMAT_FEATURE_TRANSFER_DST_BIT|VK_FORMAT_FEATURE_SAMPLED_IMAGE_BIT;
            if((f.optimalTilingFeatures&need)!=need)throw std::runtime_error("unsupported format "+std::to_string(id));
        }
        vkGetPhysicalDeviceMemoryProperties(gpu,&memory);
        VkCommandPoolCreateInfo info{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        info.queueFamilyIndex=family;ok(vkCreateCommandPool(dev,&info,nullptr,&pool),"command pool");
        VkCommandBufferAllocateInfo a{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        a.commandPool=pool;a.commandBufferCount=std::size(commands);
        ok(vkAllocateCommandBuffers(dev,&a,commands),"commands");
        VkDescriptorPoolSize sizes[]={{VK_DESCRIPTOR_TYPE_SAMPLED_IMAGE,4096},{VK_DESCRIPTOR_TYPE_STORAGE_IMAGE,3072},
            {VK_DESCRIPTOR_TYPE_SAMPLER,1536},{VK_DESCRIPTOR_TYPE_UNIFORM_BUFFER,16}};
        VkDescriptorPoolCreateInfo dp{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
        dp.maxSets=2*std::size(steps9)+4;dp.poolSizeCount=4;dp.pPoolSizes=sizes;
        ok(vkCreateDescriptorPool(dev,&dp,nullptr,&descriptors),"descriptor pool");
        uniforms(scale);
        if(edge>1024)record(resources9,steps9,alternate9,code);
        else if(edge>512)record(resources8,steps8,alternate8,code);
        else record(resources7,steps7,alternate7,code);
    }
    void submit(int slot){
        if(slot<-1 || slot>2)throw std::runtime_error("invalid LSFG40 slot");
        if(slot<0)run(&commands[parity],1);
        else{
            VkCommandBuffer batch[]{commands[parity],commands[3+parity],commands[5+3*parity+slot]};
            run(batch,3);
        }
        parity^=1;
    }
    ~Engine(){
        if(!dev)return;
        vkDeviceWaitIdle(dev);
        vkDestroyCommandPool(dev,pool,nullptr);vkDestroyDescriptorPool(dev,descriptors,nullptr);
        for(auto& p:pipelines){
            vkDestroyPipeline(dev,p.pipe,nullptr);
            vkDestroyPipelineLayout(dev,p.layout,nullptr);
            vkDestroyDescriptorSetLayout(dev,p.set,nullptr);
        }
        for(auto s:samplers)vkDestroySampler(dev,s,nullptr);
        vkDestroyBuffer(dev,constants,nullptr);vkFreeMemory(dev,uniformMemory,nullptr);
        auto release=[&](Image& im){
            vkDestroyImageView(dev,im.view,nullptr);vkDestroyImage(dev,im.image,nullptr);
            vkFreeMemory(dev,im.memory,nullptr);
        };
        for(auto& im:images)release(im);
        release(sink);
    }
};
}
