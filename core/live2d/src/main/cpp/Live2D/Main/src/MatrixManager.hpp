#pragma once

#include <CubismFramework.hpp>

#include "Math/CubismMatrix44.hpp"

class MatrixManager
{
public:
    MatrixManager();
    void SetModelWH(float mw, float mh);
    void UpdateScreenToScene(int ww, int wh);
    void ScreenToScene(float *x, float *y);
    Csm::CubismMatrix44 &GetMvp();
    void SetOffset(float x, float y);
    void SetScale(float scale);
    void Rotate(float deg);
    void InvertTransform(float* x, float* y);

    /**
     * 场景坐标 → 窗口像素（ScreenToScene 的逆）。
     * 用于把模型顶点换算回窗口像素，供轮廓命中与触摸区域计算。
     */
    void SceneToScreen(float *x, float *y);

    /**
     * 模型坐标 → 窗口像素的仿射系数。
     * x' = a*x + b*y + tx, y' = c*x + d*y + ty
     */
    struct ModelToScreenXform
    {
        float a = 1.0f, b = 0.0f, c = 0.0f, d = 1.0f, tx = 0.0f, ty = 0.0f;

        void Apply(float &x, float &y) const
        {
            const float px = a * x + b * y + tx;
            const float py = c * x + d * y + ty;
            x = px;
            y = py;
        }
    };

    /** 只有 resize 之后（UpdateScreenToScene 已跑过）取到的才是当前窗口的映射 */
    ModelToScreenXform GetModelToScreenXform();

    /** 窗口像素尺寸（resize 时由 UpdateScreenToScene 写入）；Drag 横向归一化用 */
    int GetScreenWidth() const { return _ww; }
    int GetScreenHeight() const { return _wh; }

private:
    Csm::CubismMatrix44 _screenToScene;
    Csm::CubismMatrix44 _p;
    Csm::CubismMatrix44 _m;

    float _rotation[16];

    float _offsetX;
    float _offsetY;
    float _scale;
    float _baseScale;
    int _ww;
    int _wh;
    float _mw;
    float _mh;
};