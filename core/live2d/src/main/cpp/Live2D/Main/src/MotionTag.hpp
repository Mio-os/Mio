/**
 * @brief MotionTag.hpp
 * @note 动作身份（组名 + 序号）注册表。
 *
 * 官方 ACubismMotion 不保存「这段动作来自哪个组、第几号」，而 alive2d 的 JNI 回调
 * 需要把它回传给 Java（Live2DModel#startMotion(group, no, ..., onStart, onFinish)
 * 收 BiConsumer<String, Integer>）。官方基类无法从外部继承扩展字段，所以这里不改
 * SDK 源码，改为在动作对象创建时登记、销毁时注销，回调按指针查表。
 *
 * 生命周期：登记点 = Model 中动作创建（预加载 / 额外加载 / 首次播放）；
 *          注销点 = Model::ReleaseMotions()（模型析构时调用）。
 * 线程：与原生层其余部分一致，假定只在 GL 线程访问，不做加锁。
 */

#pragma once

#include <string>
#include <unordered_map>

#include <Motion/ACubismMotion.hpp>

namespace alive2d
{

struct MotionTag
{
    std::string group;
    int no;
};

inline std::unordered_map<const Csm::ACubismMotion *, MotionTag> &MotionTags()
{
    static std::unordered_map<const Csm::ACubismMotion *, MotionTag> tags;
    return tags;
}

inline void RegisterMotionTag(const Csm::ACubismMotion *motion, const char *group, int no)
{
    if (motion == nullptr)
    {
        return;
    }

    MotionTag tag;
    tag.group = (group != nullptr) ? group : "";
    tag.no = no;
    MotionTags()[motion] = tag;
}

inline void UnregisterMotionTag(const Csm::ACubismMotion *motion)
{
    if (motion == nullptr)
    {
        return;
    }

    MotionTags().erase(motion);
}

inline const MotionTag *FindMotionTag(const Csm::ACubismMotion *motion)
{
    if (motion == nullptr)
    {
        return nullptr;
    }

    std::unordered_map<const Csm::ACubismMotion *, MotionTag> &tags = MotionTags();
    const auto it = tags.find(motion);
    if (it == tags.end())
    {
        return nullptr;
    }
    return &it->second;
}

} // namespace alive2d
